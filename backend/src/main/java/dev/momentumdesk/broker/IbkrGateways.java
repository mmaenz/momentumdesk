package dev.momentumdesk.broker;

import dev.momentumdesk.common.Http;
import dev.momentumdesk.common.Json;
import dev.momentumdesk.common.JsonHttp;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One IBKR Client Portal gateway container per signed-in user, started and stopped through the gateway-manager service
 * (the only container with access to Docker). Started when a user with an IBKR connection signs in or opens the app,
 * stopped when they sign out or have had no window open for a few minutes ({@code SessionPresence}).
 * Disabled (shared IBKR_GATEWAY_URL as before) when IBKR_GATEWAY_MANAGER_URL is empty.
 */
@Singleton
public class IbkrGateways {
    private static final Logger log = LoggerFactory.getLogger(IbkrGateways.class);
    /** must match the naming in docker/gateway-manager/manager.py */
    public static final String HOST_PREFIX = "momentumdesk-ibkr-";

    private final JsonHttp http;
    private final BrokerAccountRepository accounts;
    private final String managerUrl;
    private final String tokenFile;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();

    public IbkrGateways(JsonHttp http, BrokerAccountRepository accounts,
                        @Value("${app.ibkr.manager-url:}") String managerUrl,
                        @Value("${app.ibkr.manager-token-file:}") String tokenFile) {
        this.http = http;
        this.accounts = accounts;
        this.managerUrl = managerUrl == null ? "" : managerUrl.replaceAll("/+$", "");
        this.tokenFile = tokenFile;
    }

    public boolean enabled() {
        return !managerUrl.isBlank();
    }

    public static String host(Long userId) {
        return HOST_PREFIX + userId;
    }

    public String url(Long userId) {
        return "https://" + host(userId) + ":5000/v1/api";
    }

    public boolean running(Long userId) {
        return running.contains(userId);
    }

    public Set<Long> runningUsers() {
        return Set.copyOf(running);
    }

    /** True if the user has an IBKR connection that uses their managed gateway (no admin-set custom URL). */
    public boolean wanted(Long userId) {
        return enabled() && accounts.findByUserIdOrderByIdAsc(userId).stream()
                .anyMatch(a -> a.type() == BrokerType.IBKR && (a.gatewayUrl() == null || a.gatewayUrl().isBlank()));
    }

    /** Starts the user's gateway in the background if they need one and it is not running. */
    public void ensure(Long userId) {
        if (!enabled() || running.contains(userId)) return;
        worker.execute(() -> {
            try {
                if (!wanted(userId) || !running.add(userId)) return;
                call("POST", "/gateways/" + userId);
                log.info("IBKR gateway for user {} started", userId);
            } catch (Exception e) {
                running.remove(userId);
                log.warn("Cannot start the IBKR gateway for user {}: {}", userId, e.getMessage());
            }
        });
    }

    /** Stops the user's gateway (sign-out, idle). The IBKR session ends with it. */
    public void stop(Long userId) {
        if (!enabled() || !running.remove(userId)) return;
        worker.execute(() -> {
            try {
                call("DELETE", "/gateways/" + userId);
                log.info("IBKR gateway for user {} stopped", userId);
            } catch (Exception e) {
                log.warn("Cannot stop the IBKR gateway for user {}: {}", userId, e.getMessage());
            }
        });
    }

    /**
     * After a backend restart: the gateways that are still running (called by SessionPresence, which stops the
     * ones whose user does not come back).
     */
    public Set<Long> adopt() {
        if (!enabled()) return Set.of();
        try {
            for (var g : Json.items(call("GET", "/gateways"))) {
                long id = Json.lng(g, "user");
                if (id > 0) running.add(id);
            }
            if (!running.isEmpty()) log.info("Running IBKR gateways adopted for users {}", running);
        } catch (Exception ex) {
            log.warn("Gateway manager not reachable at {}: {}", managerUrl, ex.getMessage());
        }
        return Set.copyOf(running);
    }

    private io.micronaut.json.tree.JsonNode call(String method, String path) {
        return http.send(Http.client(), method, managerUrl + path, Map.of("Authorization", "Bearer " + token()), null);
    }

    private String token() {
        try {
            return Files.readString(Path.of(tokenFile)).strip();
        } catch (Exception e) {
            throw new IllegalStateException("gateway manager token file " + tokenFile + " not readable");
        }
    }
}
