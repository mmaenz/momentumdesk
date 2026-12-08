package dev.momentumdesk.reports;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.profile.SettingsService;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/** The latest ECB rate, for showing live USD amounts (broker equity, positions, risk) in the user's currency. */
@Controller("/api/fx")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class FxController {

    @Serdeable
    public record Fx(String currency, BigDecimal usdPerEur, LocalDate rateDate, String source) {}

    private final EcbRates ecb;
    private final SettingsService settings;

    public FxController(EcbRates ecb, SettingsService settings) {
        this.ecb = ecb;
        this.settings = settings;
    }

    @Get
    public Fx latest(Authentication auth) {
        String currency = settings.forUser(CurrentUser.id(auth)).currency();
        Map.Entry<LocalDate, BigDecimal> r = ecb.rateOn(LocalDate.now(ZoneId.of("Europe/Berlin")));
        return new Fx(currency, r.getValue(), r.getKey(), "ECB euro reference rate");
    }
}
