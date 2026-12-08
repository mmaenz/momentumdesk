package dev.momentumdesk.profile;

import dev.momentumdesk.auth.AuthController;
import dev.momentumdesk.auth.AuthController.UserView;
import dev.momentumdesk.auth.TokenIssuer;
import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.auth.PasswordHasher;
import dev.momentumdesk.auth.User;
import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.ZoneId;

@Controller("/api/profile")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class ProfileController {

    @Serdeable
    public record ProfileView(UserView user, UserSettings settings) {}

    @Serdeable
    @Introspected
    public record ProfileUpdate(@NotBlank @Size(max = 100) String displayName, @NotBlank String timezone) {}

    @Serdeable
    @Introspected
    public record PasswordChange(@NotBlank String currentPassword, @NotBlank @Size(min = 12, max = 128) String newPassword) {}

    @Serdeable
    @Introspected
    public record SettingsUpdate(
            @NotNull @DecimalMin("0") BigDecimal minPrice,
            @NotNull @DecimalMin("0") BigDecimal maxPrice,
            @NotNull @DecimalMin("0") BigDecimal maxFloatMillions,
            @NotNull @DecimalMin("0") BigDecimal minRelVolume,
            @NotNull BigDecimal minChangePct,
            @Min(0) long minVolume,
            boolean requireNews,
            boolean soundAlerts,
            boolean hotkeysEnabled,
            boolean liveTradingEnabled,
            @NotNull @DecimalMin("0") BigDecimal riskPerTrade,
            @NotNull @DecimalMin("0.1") BigDecimal rewardRiskRatio,
            @NotNull @DecimalMin("0.01") BigDecimal defaultStopCents,
            @Nullable Long defaultBrokerAccountId,
            /** EUR or USD; null keeps the current currency */
            @Nullable @jakarta.validation.constraints.Pattern(regexp = "EUR|USD") String currency) {}

    private final UserRepository users;
    private final SettingsService settings;
    private final TokenIssuer tokens;
    private final dev.momentumdesk.auth.UserKeys keys;

    public ProfileController(UserRepository users, SettingsService settings, TokenIssuer tokens,
                             dev.momentumdesk.auth.UserKeys keys) {
        this.tokens = tokens;
        this.keys = keys;
        this.users = users;
        this.settings = settings;
    }

    private User load(Authentication auth) {
        return users.findById(CurrentUser.id(auth)).orElseThrow(() -> ApiException.notFound("User"));
    }

    @Get
    public ProfileView get(Authentication auth) {
        return new ProfileView(UserView.of(load(auth)), settings.forUser(CurrentUser.id(auth)));
    }

    @Put
    public UserView update(Authentication auth, @Valid @Body ProfileUpdate req) {
        try {
            ZoneId.of(req.timezone());
        } catch (Exception e) {
            throw ApiException.badRequest("Unknown timezone " + req.timezone());
        }
        return UserView.of(users.update(load(auth).withProfile(req.displayName().trim(), req.timezone())));
    }

    @Put("/settings")
    public UserSettings updateSettings(Authentication auth, @Valid @Body SettingsUpdate r) {
        if (r.minPrice().compareTo(r.maxPrice()) > 0) throw ApiException.badRequest("minPrice must be <= maxPrice");
        Long uid = CurrentUser.id(auth);
        String currency = r.currency() != null ? r.currency() : settings.forUser(uid).currency();
        return settings.update(new UserSettings(uid, r.minPrice(), r.maxPrice(), r.maxFloatMillions(),
                r.minRelVolume(), r.minChangePct(), r.minVolume(), r.requireNews(), r.soundAlerts(), r.hotkeysEnabled(),
                r.liveTradingEnabled(), r.riskPerTrade(), r.rewardRiskRatio(), r.defaultStopCents(),
                r.defaultBrokerAccountId(), currency));
    }

    /**
     * Changes the password (also the required change after an administrator added or reset the account). All other
     * sessions end; the response carries a fresh token for this one. The key that protects the stored broker keys is
     * re-wrapped with the new password, so they stay usable (only an administrator reset loses them).
     */
    @Post("/password")
    public AuthController.TokenResponse changePassword(Authentication auth, @Valid @Body PasswordChange req) {
        User u = load(auth);
        if (!PasswordHasher.matches(req.currentPassword(), u.passwordHash())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Current password is wrong");
        }
        if (req.currentPassword().equals(req.newPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a new password that differs from the current one");
        }
        User changed = keys.rewrap(u, req.currentPassword(), req.newPassword());
        return tokens.issue(users.update(changed.withPasswordHash(PasswordHasher.hash(req.newPassword()))));
    }

    /** The user has read that a password reset deleted their broker keys. */
    @Post("/credentials-notice/ack")
    @Status(HttpStatus.NO_CONTENT)
    public void ackCredentialsNotice(Authentication auth) {
        User u = load(auth);
        if (u.credentialsNotice()) users.update(u.withCredentialsNotice(false));
    }
}
