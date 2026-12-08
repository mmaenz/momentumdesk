package dev.momentumdesk.auth;

import dev.momentumdesk.broker.IbkrGateways;
import dev.momentumdesk.realtime.Hub;
import dev.momentumdesk.realtime.UserPresence;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.annotation.Async;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Signed in" for credentials and IBKR gateways means: at least one app window is open. Signing in or opening a window
 * starts the user's IBKR gateway; signing out locks the broker keys and stops the gateway at once. When the last
 * window closes (no WebSocket for {@code app.session.idle-grace}, default 3 minutes, so reloads survive) the same
 * happens. Browsers do not reliably report a closed window, so the grace period is the dependable signal.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class SessionPresence {
    private static final Logger log = LoggerFactory.getLogger(SessionPresence.class);

    private final Hub hub;
    private final UserKeys keys;
    private final IbkrGateways gateways;
    private final Duration grace;
    /** users with no open window, since when */
    private final Map<Long, Instant> idleSince = new ConcurrentHashMap<>();

    public SessionPresence(Hub hub, UserKeys keys, IbkrGateways gateways,
                           @Value("${app.session.idle-grace:3m}") Duration grace) {
        this.hub = hub;
        this.keys = keys;
        this.gateways = gateways;
        this.grace = grace;
    }

    /** Password checked: the grace period starts now in case no window connects. */
    public void signedIn(Long userId) {
        if (hub.sessionsOf(userId) == 0) idleSince.put(userId, Instant.now());
        gateways.ensure(userId);
    }

    public void signedOut(Long userId) {
        idleSince.remove(userId);
        end(userId, "signed out");
    }

    @EventListener
    @Async
    void onPresence(UserPresence e) {
        if (e.connected()) {
            idleSince.remove(e.userId());
            gateways.ensure(e.userId());
        } else if (hub.sessionsOf(e.userId()) == 0) {
            idleSince.putIfAbsent(e.userId(), Instant.now());
        }
    }

    @EventListener
    @Async
    void onStartup(StartupEvent e) {
        // gateways that survived a backend restart get the grace period to see their user again
        for (Long id : gateways.adopt()) idleSince.putIfAbsent(id, Instant.now());
    }

    @Scheduled(fixedDelay = "30s", initialDelay = "30s")
    void sweep() {
        Instant cutoff = Instant.now().minus(grace);
        idleSince.forEach((id, since) -> {
            if (since.isAfter(cutoff)) return;
            idleSince.remove(id);
            if (hub.sessionsOf(id) == 0) end(id, "no open window for " + grace.toMinutes() + " min");
        });
        // a gateway without a known user session (e.g. started before a restart and missed): stop it too
        for (Long id : gateways.runningUsers()) {
            if (hub.sessionsOf(id) == 0 && !idleSince.containsKey(id) && !keys.isUnlocked(id)) end(id, "no session");
        }
    }

    private void end(Long userId, String why) {
        boolean wasUnlocked = keys.isUnlocked(userId);
        keys.lock(userId);
        boolean hadGateway = gateways.running(userId);
        gateways.stop(userId);
        if (wasUnlocked || hadGateway) log.info("User {}: {}; broker keys locked{}", userId, why, hadGateway ? ", IBKR gateway stopped" : "");
    }
}
