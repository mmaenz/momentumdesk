package dev.momentumdesk.notify;

import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The instance's Discord notification settings (one webhook, e.g. a server's news channel). webhookEnc is the webhook
 * URL sealed with the master key. minPrice / maxPrice: USD, null = no limit.
 */
public record DiscordSettings(
        @Nullable String webhookEnc,
        @Nullable String webhookHint,
        boolean enabled,
        int minScore,
        int maxAgeMinutes,
        @Nullable BigDecimal minPrice,
        @Nullable BigDecimal maxPrice,
        @Nullable Instant lastSentAt,
        @Nullable String lastError) {

    public static final String AAD = "discord:channel:webhook";

    public static DiscordSettings defaults() {
        return new DiscordSettings(null, null, false, 4, 60, null, null, null, null);
    }

    public boolean configured() {
        return webhookEnc != null;
    }

    public boolean active() {
        return enabled && webhookEnc != null;
    }
}
