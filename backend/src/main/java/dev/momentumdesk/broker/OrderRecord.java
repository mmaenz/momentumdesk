package dev.momentumdesk.broker;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.Instant;

@Serdeable
@MappedEntity("order_records")
public record OrderRecord(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        Long brokerAccountId,
        @Nullable String brokerOrderId,
        String symbol,
        String side,
        long qty,
        String orderType,
        @Nullable BigDecimal limitPrice,
        @Nullable BigDecimal stopLoss,
        @Nullable BigDecimal takeProfit,
        String status,
        @Nullable String message,
        @DateCreated @Nullable Instant createdAt) {

    public OrderRecord withOutcome(String brokerOrderId, String status, String message) {
        return new OrderRecord(id, userId, brokerAccountId, brokerOrderId, symbol, side, qty, orderType, limitPrice,
                stopLoss, takeProfit, status, message, createdAt);
    }
}
