package dev.momentumdesk.journal;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One round trip. side: LONG or SHORT. source: null when entered by hand, "ALPACA#{accountId}" when imported.
 * Returned to clients as JournalController.EntryView (adds P&amp;L).
 */
@MappedEntity("journal_entries")
public record JournalEntry(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        String symbol,
        String side,
        long qty,
        BigDecimal entryPrice,
        @Nullable BigDecimal exitPrice,
        Instant entryTime,
        @Nullable Instant exitTime,
        @Nullable String setup,
        @Nullable String notes,
        BigDecimal fees,
        @Nullable String source,
        @Nullable String externalRef,
        @DateCreated @Nullable Instant createdAt) {

    public boolean closed() {
        return exitPrice != null && exitTime != null;
    }

    /** Price difference × shares, before fees; null while the trade is open. */
    public BigDecimal grossPnl() {
        if (exitPrice == null || entryPrice == null) return null;
        BigDecimal perShare = exitPrice.subtract(entryPrice);
        if ("SHORT".equals(side)) perShare = perShare.negate();
        return perShare.multiply(BigDecimal.valueOf(qty));
    }

    /** Realised P&amp;L after fees, null while the trade is open. */
    public BigDecimal pnl() {
        BigDecimal g = grossPnl();
        return g == null ? null : g.subtract(fees == null ? BigDecimal.ZERO : fees);
    }
}
