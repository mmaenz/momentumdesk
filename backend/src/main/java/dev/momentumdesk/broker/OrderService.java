package dev.momentumdesk.broker;

import dev.momentumdesk.broker.BrokerModels.*;
import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.profile.SettingsService;
import io.micronaut.http.HttpStatus;
import jakarta.inject.Singleton;

@Singleton
public class OrderService {
    private final BrokerAccountRepository accounts;
    private final OrderRecordRepository records;
    private final SettingsService settings;
    private final BrokerRegistry registry;

    public OrderService(BrokerAccountRepository accounts, OrderRecordRepository records, SettingsService settings,
                        BrokerRegistry registry) {
        this.accounts = accounts;
        this.records = records;
        this.settings = settings;
        this.registry = registry;
    }

    public BrokerAccount account(Long userId, Long accountId) {
        return accounts.findByIdAndUserId(accountId, userId).orElseThrow(() -> ApiException.notFound("Broker account"));
    }

    public BrokerConnector connector(Long userId, Long accountId) {
        return registry.connectorFor(account(userId, accountId));
    }

    public OrderResult place(Long userId, Long accountId, OrderRequest raw) {
        BrokerAccount acct = account(userId, accountId);
        if (!acct.paper() && !settings.forUser(userId).liveTradingEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Live trading is disabled. Enable it in Profile → Trading if you really want to send real orders.");
        }
        OrderRequest r = OrderValidator.normalize(raw);
        OrderRecord rec = records.save(new OrderRecord(null, userId, accountId, null, r.symbol(), r.side().name(), r.qty(),
                r.type().name(), r.limitPrice(), r.stopLoss(), r.takeProfit(), "SUBMITTING", null, null));
        try {
            OrderResult res = registry.connectorFor(acct).place(r);
            records.update(rec.withOutcome(res.brokerOrderId(),
                    res.status() == null ? "SUBMITTED" : res.status().toUpperCase(), res.message()));
            return res;
        } catch (RuntimeException e) {
            records.update(rec.withOutcome(null, "REJECTED", e.getMessage()));
            throw e;
        }
    }
}
