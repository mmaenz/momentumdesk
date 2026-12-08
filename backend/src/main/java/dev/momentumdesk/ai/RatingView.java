package dev.momentumdesk.ai;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;

/**
 * score 1..5 with label very negative … very positive; null score = not rateable (error says why).
 * shared: the item's shared rating (produced once, by some user's AI) rather than the viewer's own.
 */
@Serdeable
public record RatingView(Long newsId, @Nullable Integer score, @Nullable String label, @Nullable String catalyst,
                         @Nullable String summary, @Nullable String error, String provider, @Nullable String model,
                         @Nullable Instant createdAt, boolean shared) {

    public static String label(Integer score) {
        if (score == null) return null;
        return switch (score) {
            case 1 -> "very negative";
            case 2 -> "negative";
            case 3 -> "neutral";
            case 4 -> "positive";
            case 5 -> "very positive";
            default -> null;
        };
    }

    public static RatingView of(NewsRating r) {
        Integer s = r.score() == null ? null : r.score().intValue();
        return new RatingView(r.newsId(), s, label(s), r.catalyst(), r.summary(), r.error(), r.provider(), r.model(), r.createdAt(),
                r.userId() == null);
    }
}
