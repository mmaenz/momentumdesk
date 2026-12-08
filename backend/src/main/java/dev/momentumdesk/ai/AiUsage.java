package dev.momentumdesk.ai;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/** What is known about an AI service's quota and cost (see V10, V11). One row per service, created on the first report. */
@MappedEntity("ai_provider_usage")
public record AiUsage(
        @Id Long connectionId,
        @Nullable Integer quotaLimit,
        @Nullable Integer quotaRemaining,
        @Nullable Long quotaWindowS,
        @Nullable Instant quotaResetAt,
        @Nullable Integer learnedDailyLimit,
        @Nullable Instant exhaustedUntil,
        @Nullable String exhaustedReason,
        Instant updatedAt,
        /** cost this calendar month (UTC) in USD cents, from the provider's cost API */
        @Nullable Long costMonthCents,
        /** prepaid credit left in USD cents (xAI) */
        @Nullable Long creditLeftCents,
        @Nullable Instant costCheckedAt,
        @Nullable String costError) {

    static AiUsage empty(Long connectionId) {
        return new AiUsage(connectionId, null, null, null, null, null, null, null, Instant.now(), null, null, null, null);
    }

    AiUsage withQuota(QuotaHeaders.Window w) {
        return new AiUsage(connectionId, w.limit(), w.remaining(), w.windowSeconds(), Instant.now().plusSeconds(w.resetSeconds()),
                learnedDailyLimit, exhaustedUntil, exhaustedReason, Instant.now(), costMonthCents, creditLeftCents, costCheckedAt, costError);
    }

    AiUsage withExhausted(@Nullable Instant until, @Nullable String reason, @Nullable Integer learned) {
        return new AiUsage(connectionId, quotaLimit, quotaRemaining, quotaWindowS, quotaResetAt,
                learned != null ? learned : learnedDailyLimit, until, until == null ? null : reason, Instant.now(),
                costMonthCents, creditLeftCents, costCheckedAt, costError);
    }

    AiUsage withoutQuota() {
        return new AiUsage(connectionId, null, null, null, null, learnedDailyLimit, exhaustedUntil, exhaustedReason, Instant.now(),
                costMonthCents, creditLeftCents, costCheckedAt, costError);
    }

    /** Result of a cost check: the numbers, or (error != null) why it failed; numbers of an earlier check are kept then. */
    AiUsage withCost(@Nullable Long costMonth, @Nullable Long creditLeft, @Nullable String error) {
        boolean ok = error == null;
        return new AiUsage(connectionId, quotaLimit, quotaRemaining, quotaWindowS, quotaResetAt, learnedDailyLimit, exhaustedUntil,
                exhaustedReason, Instant.now(), ok ? costMonth : costMonthCents, ok ? creditLeft : creditLeftCents, Instant.now(), error);
    }
}
