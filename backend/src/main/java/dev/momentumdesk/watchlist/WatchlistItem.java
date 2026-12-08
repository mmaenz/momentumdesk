package dev.momentumdesk.watchlist;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;

@Serdeable
@MappedEntity("watchlist_items")
public record WatchlistItem(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        String symbol,
        @Nullable String note,
        @DateCreated @Nullable Instant createdAt) {}
