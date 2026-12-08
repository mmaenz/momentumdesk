package dev.momentumdesk.watchlist;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.Instant;

/** addedPrice: last price (USD) when the symbol was added; null until known (filled in from history). */
@Serdeable
@MappedEntity("watchlist_items")
public record WatchlistItem(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        String symbol,
        @Nullable String note,
        @DateCreated @Nullable Instant createdAt,
        @Nullable BigDecimal addedPrice) {}
