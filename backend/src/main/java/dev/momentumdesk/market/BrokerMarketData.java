package dev.momentumdesk.market;

import dev.momentumdesk.broker.BrokerAccount;
import dev.momentumdesk.broker.BrokerRegistry;
import dev.momentumdesk.broker.BrokerSecrets;
import dev.momentumdesk.broker.OrderService;
import jakarta.inject.Singleton;

/** Market data from the market behind one of the user's broker accounts: Alpaca's data API or the IBKR gateway. */
@Singleton
public class BrokerMarketData {
    private final OrderService orders;
    private final BrokerRegistry registry;
    private final AlpacaDataClient alpaca;
    private final BrokerSecrets secrets;

    public BrokerMarketData(OrderService orders, BrokerRegistry registry, AlpacaDataClient alpaca, BrokerSecrets secrets) {
        this.orders = orders;
        this.registry = registry;
        this.alpaca = alpaca;
        this.secrets = secrets;
    }

    public MarketData forAccount(Long userId, Long accountId) {
        BrokerAccount a = orders.account(userId, accountId);
        return switch (a.type()) {
            case ALPACA -> alpaca.withKeys(secrets.apiKey(a), secrets.apiSecret(a));
            case IBKR -> registry.ibkr(registry.gatewayUrl(a), a.ibkrAccountId());
        };
    }
}
