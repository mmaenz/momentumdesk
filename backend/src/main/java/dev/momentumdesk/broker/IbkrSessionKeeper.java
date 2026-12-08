package dev.momentumdesk.broker;

import io.micronaut.scheduling.annotation.Scheduled;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.Set;

/** Pings every running IBKR gateway so the brokerage session does not time out. */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class IbkrSessionKeeper {
    private static final Logger log = LoggerFactory.getLogger(IbkrSessionKeeper.class);
    private final BrokerAccountRepository accounts;
    private final BrokerRegistry registry;
    private final IbkrGateways gateways;

    public IbkrSessionKeeper(BrokerAccountRepository accounts, BrokerRegistry registry, IbkrGateways gateways) {
        this.accounts = accounts;
        this.registry = registry;
        this.gateways = gateways;
    }

    @Scheduled(fixedDelay = "55s", initialDelay = "30s")
    void tickle() {
        Set<String> urls = new HashSet<>();
        for (BrokerAccount a : accounts.findByType(BrokerType.IBKR)) {
            boolean managed = gateways.enabled() && (a.gatewayUrl() == null || a.gatewayUrl().isBlank());
            if (managed && !gateways.running(a.userId())) continue; // a stopped per-user gateway
            urls.add(registry.gatewayUrl(a));
        }
        for (String url : urls) {
            try {
                registry.ibkr(url, null).tickle();
            } catch (Exception e) {
                log.debug("IBKR tickle failed for {}: {}", url, e.getMessage());
            }
        }
    }
}
