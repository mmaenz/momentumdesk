package dev.momentumdesk.broker;

import dev.momentumdesk.common.Http;
import dev.momentumdesk.common.JsonHttp;
import dev.momentumdesk.config.AppConfig;
import jakarta.inject.Singleton;

import java.net.http.HttpClient;

@Singleton
public class BrokerRegistry {
    private final AppConfig.Brokers cfg;
    private final BrokerSecrets secrets;
    private final JsonHttp http;
    private final IbkrGateways gateways;

    public BrokerRegistry(AppConfig config, BrokerSecrets secrets, JsonHttp http, IbkrGateways gateways) {
        this.cfg = config.brokers();
        this.secrets = secrets;
        this.http = http;
        this.gateways = gateways;
    }

    public BrokerConnector connectorFor(BrokerAccount a) {
        return switch (a.type()) {
            case ALPACA -> new AlpacaBrokerConnector(http, a.paper() ? cfg.alpacaPaperUrl() : cfg.alpacaLiveUrl(),
                    requireKey(a, secrets.apiKey(a)), requireKey(a, secrets.apiSecret(a)));
            case IBKR -> ibkr(gatewayUrl(a), a.ibkrAccountId());
        };
    }

    public IbkrBrokerConnector ibkr(String gatewayUrl, String accountId) {
        return new IbkrBrokerConnector(http, ibkrClient(), gatewayUrl, accountId == null ? "-" : accountId,
                cfg.ibkrMaxReplyConfirmations());
    }

    private static String requireKey(BrokerAccount a, String v) {
        if (v == null) throw new BrokerException("No API key stored for " + a.label() + ": enter it under Profile → Brokers");
        return v;
    }

    /** An admin-set custom URL, else the user's own managed gateway, else the shared IBKR_GATEWAY_URL. */
    public String gatewayUrl(BrokerAccount a) {
        if (a.gatewayUrl() != null && !a.gatewayUrl().isBlank()) return a.gatewayUrl();
        return gateways.enabled() ? gateways.url(a.userId()) : cfg.ibkrGatewayUrl();
    }

    private HttpClient ibkrClient() {
        return cfg.ibkrTrustSelfSigned() ? Http.insecureClient() : Http.client();
    }
}
