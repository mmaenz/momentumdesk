package dev.momentumdesk.ai;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/**
 * A user's rating preferences; the AI services themselves are {@link AiConnection}s.
 * scope: ALL_TAGGED (every news item with a ticker) or MY_SYMBOLS (watchlist + scanner leaders).
 * rotation: unused (the rotation is an instance setting, AiRotation).
 * dailyLimit: ratings per UTC day by all the user's services together, also when other users' runs use them.
 */
@MappedEntity("user_ai_settings")
public record UserAiSettings(
        @Id Long userId,
        boolean autoRate,
        String scope,
        int dailyLimit,
        String rotation,
        @Nullable String lastError,
        @Nullable Instant lastErrorAt,
        Instant updatedAt) {

    public static final String ALL_TAGGED = "ALL_TAGGED";
    public static final String MY_SYMBOLS = "MY_SYMBOLS";
    public static final String ROUND_ROBIN = "ROUND_ROBIN";
    public static final String FAILOVER = "FAILOVER";

    public static UserAiSettings defaults(Long userId) {
        return new UserAiSettings(userId, true, ALL_TAGGED, 200, ROUND_ROBIN, null, null, Instant.now());
    }

    public UserAiSettings withError(@Nullable String error) {
        return new UserAiSettings(userId, autoRate, scope, dailyLimit, rotation, error, error == null ? null : Instant.now(), updatedAt);
    }
}
