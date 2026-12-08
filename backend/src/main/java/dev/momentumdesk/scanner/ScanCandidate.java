package dev.momentumdesk.scanner;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;

/** Market-wide metrics for one symbol, computed each scan cycle. Unknown numbers are null. */
@Serdeable
public record ScanCandidate(
        String symbol,
        @Nullable String companyName,
        double price,
        double prevClose,
        double changePct,
        double gapPct,
        @Nullable Double change5mPct,
        long volume,
        @Nullable Long avgVolume,
        @Nullable Double relVolume,
        @Nullable Long floatShares,
        @Nullable String floatSource,
        double dayHigh,
        double dayLow,
        boolean nearHighOfDay,
        @Nullable Long newsId,
        @Nullable String newsTitle,
        @Nullable String newsUrl,
        @Nullable String newsSource,
        @Nullable Instant newsTime,
        double score,
        Instant updatedAt) {

    public boolean hasNews() {
        return newsTitle != null;
    }

    /**
     * Ranking heuristic: day change, relative volume, small float, catalyst and short-term momentum.
     * Each term is capped so one extreme value doesn't dominate.
     */
    public static double computeScore(double changePct, Double relVolume, Long floatShares, boolean news, Double change5m) {
        double s = Math.min(changePct, 200);
        if (relVolume != null) s += Math.min(relVolume, 50) * 2.0;
        if (floatShares != null && floatShares > 0) s += Math.max(0, 20 - floatShares / 1_000_000.0) * 1.5;
        if (news) s += 15;
        if (change5m != null) s += Math.max(-10, Math.min(change5m, 20)) * 2.0;
        return Math.round(s * 10) / 10.0;
    }
}
