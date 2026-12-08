package dev.momentumdesk.auth;

import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import dev.momentumdesk.broker.BrokerSecrets;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;


/**
 * Login. Accounts are created, changed and deleted only from the command line ({@code ./setup.sh users}); nothing works
 * until the first administrator has been created with the setup script: until then login answers "access denied".
 */
@Controller("/api/auth")
@Secured(SecurityRule.IS_ANONYMOUS)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AuthController {
    static final String NOT_SET_UP = "Access denied: this MomentumDesk instance has not been set up yet.";

    /** login = login name or e-mail address */
    @Serdeable
    @Introspected
    public record LoginRequest(@NotBlank String login, @NotBlank String password) {}

    /** credentialsNotice: a password reset deleted the stored broker keys; the UI asks the user to enter them again. */
    @Serdeable
    public record UserView(Long id, String username, String email, String displayName, String role, String timezone,
                           boolean mustChangePassword, boolean credentialsNotice) {
        public static UserView of(User u) {
            return new UserView(u.id(), u.username(), u.email(), u.displayName(), u.role(), u.timezone(),
                    u.mustChangePassword(), u.credentialsNotice());
        }
    }

    @Serdeable
    public record TokenResponse(String token, UserView user) {}

    private static final String DUMMY_HASH = PasswordHasher.hash("not-a-real-password");

    private final UserRepository users;
    private final TokenIssuer tokens;
    private final UserKeys keys;
    private final BrokerSecrets brokerSecrets;
    private final SessionPresence presence;

    public AuthController(UserRepository users, TokenIssuer tokens, UserKeys keys, BrokerSecrets brokerSecrets,
                          SessionPresence presence) {
        this.users = users;
        this.tokens = tokens;
        this.keys = keys;
        this.brokerSecrets = brokerSecrets;
        this.presence = presence;
    }

    private void requireSetUp() {
        if (users.count() == 0) throw new ApiException(HttpStatus.FORBIDDEN, NOT_SET_UP);
    }

    @Post("/login")
    public TokenResponse login(@Valid @Body LoginRequest req) {
        requireSetUp();
        String login = req.login().trim().toLowerCase();
        var found = login.contains("@") ? users.findByEmail(login) : users.findByUsername(login);
        // same work whether or not the account exists, so response times don't reveal login names
        if (found.isEmpty()) PasswordHasher.matches(req.password(), DUMMY_HASH);
        User u = found
                .filter(x -> PasswordHasher.matches(req.password(), x.passwordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Invalid login or password"));
        // the password unlocks the key of the stored broker keys until sign-out
        User unlocked = keys.unlock(u, req.password());
        if (unlocked != u) u = users.update(unlocked);
        if (brokerSecrets.afterUnlock(u.id()) && !u.credentialsNotice()) u = users.update(u.withCredentialsNotice(true));
        presence.signedIn(u.id());
        return respond(u);
    }

    /** Locks the broker keys and stops the user's IBKR gateway. The token itself expires on its own. */
    @Post("/logout")
    @Secured(SecurityRule.IS_AUTHENTICATED)
    @Status(HttpStatus.NO_CONTENT)
    public void logout(Authentication auth) {
        presence.signedOut(CurrentUser.id(auth));
    }

    private TokenResponse respond(User u) {
        return tokens.issue(u);
    }
}
