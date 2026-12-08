package dev.momentumdesk.broker;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.http.cookie.Cookie;
import io.micronaut.http.cookie.SameSite;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The user's own IBKR gateway and its login page.
 * <p>
 * The login page is served by nginx on its own HTTPS port (IBKR_LOGIN_PORT), which forwards every request to the
 * gateway of the signed-in user only. Because the app's sign-in token is not a cookie, the browser gets one: the app
 * asks for a one-time ticket ({@code POST /ticket}), opens {@code https://host:port/_md/start?t=…}, which sets a signed,
 * HttpOnly cookie naming the user ({@code GET /start}); nginx checks it on every request ({@code GET /auth}) and learns
 * which gateway container to forward to.
 */
@Controller("/api/ibkr/gateway")
@ExecuteOn(TaskExecutors.BLOCKING)
public class IbkrGatewayController {
    static final String COOKIE = "md_gw";
    private static final Duration TICKET_TTL = Duration.ofSeconds(60);
    private static final Duration COOKIE_TTL = Duration.ofHours(2);
    private static final SecureRandom RANDOM = new SecureRandom();

    @Serdeable
    public record GatewayStatus(boolean managed, boolean needed, boolean running, @Nullable Boolean authenticated,
                                int loginPort, @Nullable String message) {}

    @Serdeable
    public record Ticket(String ticket, int loginPort) {}

    private record Pending(Long userId, Instant expires) {}

    private final IbkrGateways gateways;
    private final BrokerRegistry registry;
    private final int loginPort;
    private final Map<String, Pending> tickets = new ConcurrentHashMap<>();
    /** per process: cookies end with a backend restart (the user clicks "Log in to IBKR" again) */
    private final byte[] macKey = new byte[32];

    public IbkrGatewayController(IbkrGateways gateways, BrokerRegistry registry,
                                 @Value("${app.ibkr.login-port:4218}") int loginPort) {
        this.gateways = gateways;
        this.registry = registry;
        this.loginPort = loginPort;
        RANDOM.nextBytes(macKey);
    }

    @Get("/status")
    @Secured(SecurityRule.IS_AUTHENTICATED)
    public GatewayStatus status(Authentication auth) {
        Long id = CurrentUser.id(auth);
        if (!gateways.enabled()) return new GatewayStatus(false, false, false, null, loginPort, null);
        boolean needed = gateways.wanted(id);
        if (!needed) return new GatewayStatus(true, false, false, null, loginPort, null);
        if (!gateways.running(id)) {
            gateways.ensure(id);
            return new GatewayStatus(true, true, false, null, loginPort, "starting");
        }
        try {
            boolean ok = registry.ibkr(gateways.url(id), null).authenticated();
            return new GatewayStatus(true, true, true, ok, loginPort, null);
        } catch (Exception e) {
            // no answer yet: the gateway process needs a few seconds after the container starts
            return new GatewayStatus(true, true, true, null, loginPort, "starting");
        }
    }

    @Post("/ticket")
    @Secured(SecurityRule.IS_AUTHENTICATED)
    public Ticket ticket(Authentication auth) {
        Long id = CurrentUser.id(auth);
        if (!gateways.enabled()) throw ApiException.badRequest("Per-user IBKR gateways are not enabled on this server");
        if (!gateways.wanted(id)) throw ApiException.badRequest("Add an IBKR connection under Profile → Brokers first");
        gateways.ensure(id);
        Instant now = Instant.now();
        tickets.values().removeIf(p -> p.expires().isBefore(now));
        byte[] raw = new byte[24];
        RANDOM.nextBytes(raw);
        String t = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tickets.put(t, new Pending(id, now.plus(TICKET_TTL)));
        return new Ticket(t, loginPort);
    }

    /** Opened in the browser on the login port: exchanges the one-time ticket for the gateway cookie. */
    @Get("/start")
    @Secured(SecurityRule.IS_ANONYMOUS)
    public HttpResponse<?> start(@QueryValue("t") @Nullable String t) {
        Pending p = t == null ? null : tickets.remove(t);
        if (p == null || p.expires().isBefore(Instant.now())) {
            return HttpResponse.status(HttpStatus.FORBIDDEN).body("This IBKR login link has expired. Open it again from MomentumDesk.");
        }
        Cookie c = Cookie.of(COOKIE, sign(p.userId(), Instant.now().plus(COOKIE_TTL)))
                .httpOnly(true).secure(true).sameSite(SameSite.Lax).path("/").maxAge(COOKIE_TTL);
        return HttpResponse.redirect(URI.create("/")).cookie(c);
    }

    /** nginx auth_request for every request on the login port: 200 + the user's gateway host, or 401. */
    @Get("/auth")
    @Secured(SecurityRule.IS_ANONYMOUS)
    public HttpResponse<?> check(@CookieValue(COOKIE) @Nullable String cookie) {
        Long id = verify(cookie);
        if (id == null || !gateways.running(id)) return HttpResponse.status(HttpStatus.UNAUTHORIZED);
        return HttpResponse.ok().header("X-Md-Gateway", IbkrGateways.host(id));
    }

    String sign(Long userId, Instant expires) {
        String payload = userId + "." + expires.getEpochSecond();
        return payload + "." + mac(payload);
    }

    Long verify(String cookie) {
        if (cookie == null) return null;
        String[] p = cookie.split("\\.");
        if (p.length != 3) return null;
        String expected = mac(p[0] + "." + p[1]);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), p[2].getBytes(StandardCharsets.US_ASCII))) return null;
        try {
            if (Instant.ofEpochSecond(Long.parseLong(p[1])).isBefore(Instant.now())) return null;
            return Long.valueOf(p[0]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String mac(String payload) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(macKey, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(m.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
