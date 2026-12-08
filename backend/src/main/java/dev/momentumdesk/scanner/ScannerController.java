package dev.momentumdesk.scanner;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.market.MarketClock;
import dev.momentumdesk.profile.SettingsService;
import dev.momentumdesk.profile.UserSettings;
import dev.momentumdesk.reports.EcbRates;
import dev.momentumdesk.scanner.ScannerFilter.ScanRow;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

@Controller("/api/scanner")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class ScannerController {

    @Serdeable
    public record PresetView(String id, String label, String description) {}

    @Serdeable
    public record ScanResponse(String preset, Instant updatedAt, String session, String error,
                               ScanCriteria criteria, int universe, List<ScanRow> rows) {}

    private final ScannerService scanner;
    private final SettingsService settings;
    private final EcbRates ecb;

    public ScannerController(ScannerService scanner, SettingsService settings, EcbRates ecb) {
        this.scanner = scanner;
        this.settings = settings;
        this.ecb = ecb;
    }

    /** USD per unit of the user's currency: the price range is entered in that currency. 1 if ECB is unreachable. */
    private double usdPerUnit(String currency) {
        if (!"EUR".equals(currency)) return 1;
        try {
            return ecb.usdPerEur(LocalDate.now(ZoneId.of("Europe/Berlin"))).doubleValue();
        } catch (Exception e) {
            return 1;
        }
    }

    @Get("/presets")
    public List<PresetView> presets() {
        return Arrays.stream(ScanPreset.values()).map(p -> new PresetView(p.name(), p.label, p.description)).toList();
    }

    @Get
    public ScanResponse scan(Authentication auth, @QueryValue(defaultValue = "MOMENTUM") String preset,
                             @QueryValue(defaultValue = "50") int limit) {
        ScanPreset p;
        try {
            p = ScanPreset.valueOf(preset.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Unknown preset " + preset);
        }
        UserSettings us = settings.forUser(CurrentUser.id(auth));
        ScanCriteria k = ScanCriteria.of(us, usdPerUnit(us.currency()));
        List<ScanCandidate> all = scanner.latest();
        return new ScanResponse(p.name(), scanner.updatedAt(), MarketClock.session(Instant.now()).name(),
                scanner.lastError(), k, all.size(), ScannerFilter.apply(all, k, p, Math.min(Math.max(limit, 1), 200)));
    }
}
