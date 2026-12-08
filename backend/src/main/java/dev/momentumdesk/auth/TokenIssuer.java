package dev.momentumdesk.auth;

import dev.momentumdesk.common.ApiException;
import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpStatus;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.token.generator.TokenGenerator;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;

/**
 * Issues sign-in tokens. Claims: sub = user id, roles, username, tv = token version (see {@link TokenVersionValidator}),
 * pwc = password change required.
 */
@Singleton
public class TokenIssuer {
    public static final String TOKEN_VERSION = "tv";
    public static final String PASSWORD_CHANGE = "pwc";

    private final TokenGenerator tokens;
    private final TokenVersionValidator validator;
    private final int ttlSeconds;

    public TokenIssuer(TokenGenerator tokens, TokenVersionValidator validator,
                       @Value("${micronaut.security.token.generator.access-token.expiration:43200}") int ttlSeconds) {
        this.tokens = tokens;
        this.validator = validator;
        this.ttlSeconds = ttlSeconds;
    }

    public AuthController.TokenResponse issue(User u) {
        validator.forget(u.id());
        Authentication auth = Authentication.build(String.valueOf(u.id()), List.of(u.role()), Map.of(
                "username", u.username(), TOKEN_VERSION, u.tokenVersion(), PASSWORD_CHANGE, u.mustChangePassword()));
        String token = tokens.generateToken(auth, ttlSeconds)
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot issue token"));
        return new AuthController.TokenResponse(token, AuthController.UserView.of(u));
    }
}
