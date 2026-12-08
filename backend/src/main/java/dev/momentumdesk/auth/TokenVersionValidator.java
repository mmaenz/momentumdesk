package dev.momentumdesk.auth;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.security.token.Claims;
import io.micronaut.security.token.jwt.validator.GenericJwtClaimsValidator;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checked for every sign-in token (REST and WebSocket):
 * <ul>
 *   <li>the user still exists and the token's version matches: a password change or reset (raises the version) and
 *       deleting the user end all sessions;</li>
 *   <li>while a password change is required, the token only works for changing the password.</li>
 * </ul>
 * User state is cached for a few seconds; the command-line user tool runs in another process, so changes made there
 * take effect within {@link #TTL}.
 */
@Singleton
public class TokenVersionValidator implements GenericJwtClaimsValidator<HttpRequest<?>> {
    static final Duration TTL = Duration.ofSeconds(5);

    private record State(boolean exists, int tokenVersion, boolean mustChange, Instant at) {}

    private final UserRepository users;
    private final Map<Long, State> cache = new ConcurrentHashMap<>();

    public TokenVersionValidator(UserRepository users) {
        this.users = users;
    }

    public void forget(Long userId) {
        if (userId != null) cache.remove(userId);
    }

    /** Requests allowed while the password must be changed. */
    static boolean allowedDuringPasswordChange(@Nullable HttpRequest<?> request) {
        if (request == null) return false; // WebSocket
        String path = request.getPath();
        return request.getMethod() == HttpMethod.POST && (path.equals("/api/profile/password") || path.equals("/api/auth/logout"))
                || request.getMethod() == HttpMethod.GET && (path.equals("/api/profile") || path.equals("/api/system/status"));
    }

    @Override
    public boolean validate(Claims claims, @Nullable HttpRequest<?> request) {
        long id;
        try {
            id = Long.parseLong(String.valueOf(claims.get(Claims.SUBJECT)));
        } catch (NumberFormatException e) {
            return false;
        }
        State s = cache.get(id);
        if (s == null || s.at().plus(TTL).isBefore(Instant.now())) {
            s = users.findById(id).map(u -> new State(true, u.tokenVersion(), u.mustChangePassword(), Instant.now()))
                    .orElseGet(() -> new State(false, -1, false, Instant.now()));
            cache.put(id, s);
        }
        if (!s.exists()) return false;
        Object tv = claims.get(TokenIssuer.TOKEN_VERSION);
        if (!(tv instanceof Number n) || n.intValue() != s.tokenVersion()) return false;
        return !s.mustChange() || allowedDuringPasswordChange(request);
    }
}
