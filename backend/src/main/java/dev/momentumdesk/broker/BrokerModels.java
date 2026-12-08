package dev.momentumdesk.broker;

import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.Instant;

public final class BrokerModels {
    private BrokerModels() {}

    public enum Side { BUY, SELL;
        public Side opposite() { return this == BUY ? SELL : BUY; }
    }

    public enum OrderType { MARKET, LIMIT }

    public enum TimeInForce { DAY, GTC }

    /**
     * An entry order with optional attached exits. stopLoss + takeProfit = bracket order,
     * only one of them = one-triggers-other order.
     */
    @Serdeable
    @Introspected
    public record OrderRequest(
            @NotBlank String symbol,
            @NotNull Side side,
            @Positive long qty,
            @NotNull OrderType type,
            @Nullable BigDecimal limitPrice,
            @Nullable BigDecimal stopLoss,
            @Nullable BigDecimal takeProfit,
            @Nullable TimeInForce timeInForce,
            boolean extendedHours) {

        public TimeInForce tif() {
            return timeInForce == null ? TimeInForce.DAY : timeInForce;
        }
    }

    @Serdeable
    public record AccountInfo(String accountId, String currency, BigDecimal equity, BigDecimal cash,
                              BigDecimal buyingPower, String status) {}

    @Serdeable
    public record Position(String symbol, BigDecimal qty, BigDecimal avgPrice, BigDecimal marketPrice,
                           BigDecimal marketValue, BigDecimal unrealizedPnl) {}

    @Serdeable
    public record BrokerOrder(String id, String parentId, String symbol, String side, BigDecimal qty, String type,
                              BigDecimal limitPrice, BigDecimal stopPrice, String status, Instant createdAt) {}

    @Serdeable
    public record OrderResult(String brokerOrderId, String status, String message) {}

    /** One execution. side: BUY or SELL (short sales are SELL). */
    @Serdeable
    public record Fill(String id, String symbol, Side side, java.math.BigDecimal qty, java.math.BigDecimal price,
                       java.time.Instant time) {}
}
