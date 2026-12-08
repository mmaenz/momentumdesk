package dev.momentumdesk.alerts;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.Instant;

/** direction: ABOVE or BELOW */
@Serdeable
@MappedEntity("price_alerts")
public record PriceAlert(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        String symbol,
        String direction,
        BigDecimal price,
        boolean active,
        @DateCreated @Nullable Instant createdAt,
        @Nullable Instant triggeredAt) {

    public boolean hit(double last) {
        double p = price.doubleValue();
        return "ABOVE".equals(direction) ? last >= p : last <= p;
    }

    public PriceAlert triggered(Instant at) {
        return new PriceAlert(id, userId, symbol, direction, price, false, createdAt, at);
    }
}
