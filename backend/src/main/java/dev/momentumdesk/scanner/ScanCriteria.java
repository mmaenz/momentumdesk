package dev.momentumdesk.scanner;

import dev.momentumdesk.profile.UserSettings;
import io.micronaut.serde.annotation.Serdeable;

/** A user's thresholds. maxFloat is in shares. */
@Serdeable
public record ScanCriteria(double minPrice, double maxPrice, double maxFloat, double minRelVolume,
                           double minChangePct, long minVolume, boolean requireNews) {

    public static ScanCriteria of(UserSettings s) {
        return of(s, 1);
    }

    /** usdPerUnit converts the price range from the user's currency into USD (the scanner's data is in USD). */
    public static ScanCriteria of(UserSettings s, double usdPerUnit) {
        return new ScanCriteria(s.minPrice().doubleValue() * usdPerUnit, s.maxPrice().doubleValue() * usdPerUnit,
                s.maxFloatMillions().doubleValue() * 1_000_000, s.minRelVolume().doubleValue(),
                s.minChangePct().doubleValue(), s.minVolume(), s.requireNews());
    }

    public static ScanCriteria defaults() {
        return new ScanCriteria(2, 20, 20_000_000, 5, 10, 100_000, false);
    }
}
