package dev.momentumdesk.profile;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.util.Set;

@Serdeable
@MappedEntity("user_settings")
public record UserSettings(
        @Id Long userId,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        BigDecimal maxFloatMillions,
        BigDecimal minRelVolume,
        BigDecimal minChangePct,
        long minVolume,
        boolean requireNews,
        boolean soundAlerts,
        boolean hotkeysEnabled,
        boolean liveTradingEnabled,
        BigDecimal riskPerTrade,
        BigDecimal rewardRiskRatio,
        BigDecimal defaultStopCents,
        @Nullable Long defaultBrokerAccountId,
        String currency) {

    /** Currencies for money amounts; USD amounts are converted at ECB euro reference rates. */
    public static final Set<String> CURRENCIES = Set.of("EUR", "USD");
    public static final String DEFAULT_CURRENCY = "EUR";

    public static UserSettings defaults(Long userId) {
        return new UserSettings(userId, new BigDecimal("2"), new BigDecimal("20"), new BigDecimal("20"),
                new BigDecimal("5"), new BigDecimal("10"), 100_000, false, true, false, false,
                new BigDecimal("100"), new BigDecimal("2"), new BigDecimal("0.20"), null, DEFAULT_CURRENCY);
    }
}
