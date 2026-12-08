package dev.momentumdesk.ai;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/**
 * One AI service a user has configured (a user can have several; they are used in turn, shared ones by everyone). The API key / AWS secret is
 * AES-GCM encrypted. dailyLimit: optional cap for this service (e.g. a free tier's quota), null = no own cap; it counts
 * per limitPeriod (DAY or MONTH, UTC).
 */
@MappedEntity("user_ai_providers")
public record AiConnection(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        String provider,
        @Nullable String model,
        @Nullable String apiKeyEnc,
        @Nullable String apiKeyHint,
        @Nullable String baseUrl,
        @Nullable String keyId,
        @Nullable String region,
        boolean enabled,
        int position,
        @Nullable Integer dailyLimit,
        String limitPeriod,
        /** optional: admin / management key of the provider account, to read its costs (ANTHROPIC, OPENAI, GROK) */
        @Nullable String adminKeyEnc,
        @Nullable String adminKeyHint,
        /** optional: monthly budget in USD cents; usage = this month's cost ÷ budget */
        @Nullable Integer monthlyBudgetCents,
        /** xAI team ID (found from the management key if empty) */
        @Nullable String billingAccount,
        @Nullable String lastError,
        @Nullable Instant lastErrorAt,
        @DateCreated @Nullable Instant createdAt,
        /** other users' rating runs may use it too (the owner pays; owner's limits apply) */
        boolean shared) {

    public static final String DAY = "DAY";
    public static final String MONTH = "MONTH";

    public boolean monthly() {
        return MONTH.equals(limitPeriod);
    }

    public AiProvider providerEnum() {
        try {
            return AiProvider.valueOf(provider);
        } catch (Exception e) {
            return AiProvider.NONE;
        }
    }

    public String effectiveModel() {
        return model == null || model.isBlank() ? providerEnum().defaultModel : model;
    }

    public String label() {
        return providerEnum().label + (providerEnum().models.isEmpty() ? "" : " · " + effectiveModel());
    }

    public AiConnection withError(@Nullable String error) {
        return new AiConnection(id, userId, provider, model, apiKeyEnc, apiKeyHint, baseUrl, keyId, region, enabled, position,
                dailyLimit, limitPeriod, adminKeyEnc, adminKeyHint, monthlyBudgetCents, billingAccount, error, error == null ? null : Instant.now(), createdAt, shared);
    }

    public AiConnection withKeys(@Nullable String apiKeyEnc, @Nullable String adminKeyEnc) {
        return new AiConnection(id, userId, provider, model, apiKeyEnc, apiKeyHint, baseUrl, keyId, region, enabled, position,
                dailyLimit, limitPeriod, adminKeyEnc, adminKeyHint, monthlyBudgetCents, billingAccount, lastError, lastErrorAt, createdAt, shared);
    }

    public AiConnection withPosition(int p) {
        return new AiConnection(id, userId, provider, model, apiKeyEnc, apiKeyHint, baseUrl, keyId, region, enabled, p,
                dailyLimit, limitPeriod, adminKeyEnc, adminKeyHint, monthlyBudgetCents, billingAccount, lastError, lastErrorAt, createdAt, shared);
    }
}
