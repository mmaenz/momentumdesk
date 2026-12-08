package dev.momentumdesk.realtime;

import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.json.JsonMapper;
import io.micronaut.websocket.WebSocketSession;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal pub/sub over WebSocket. Browsers authenticate with their JWT, then subscribe to
 * destinations such as /topic/scanner, /topic/news, /topic/trades/{SYM}, /topic/bars/{SYM}
 * and /user/queue/alerts (delivered only to the owning user).
 * Server → client frames: {"dest": "...", "body": {...}}
 */
@Singleton
public class Hub {
    private static final Logger log = LoggerFactory.getLogger(Hub.class);

    private static final class Client {
        final WebSocketSession session;
        final Set<String> topics = ConcurrentHashMap.newKeySet();
        volatile String userId;

        Client(WebSocketSession session) {
            this.session = session;
        }
    }

    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final JsonMapper json;
    private final ApplicationEventPublisher<UserPresence> presence;

    public Hub(JsonMapper json, ApplicationEventPublisher<UserPresence> presence) {
        this.json = json;
        this.presence = presence;
    }

    private void announce(String userId, boolean connected) {
        try {
            presence.publishEvent(new UserPresence(Long.valueOf(userId), connected));
        } catch (Exception e) {
            log.warn("Presence event failed: {}", e.getMessage());
        }
    }

    /** Open, signed-in windows of the user. */
    public int sessionsOf(Long userId) {
        String id = String.valueOf(userId);
        return (int) clients.values().stream().filter(c -> id.equals(c.userId) && c.session.isOpen()).count();
    }

    void open(WebSocketSession s) {
        clients.put(s.getId(), new Client(s));
    }

    void close(WebSocketSession s) {
        Client c = clients.remove(s.getId());
        if (c != null && c.userId != null) announce(c.userId, false);
    }

    void authenticate(WebSocketSession s, String userId) {
        Client c = clients.get(s.getId());
        if (c == null) return;
        String before = c.userId;
        c.userId = userId;
        if (before != null && !before.equals(userId)) announce(before, false);
        announce(userId, true);
    }

    boolean authenticated(WebSocketSession s) {
        Client c = clients.get(s.getId());
        return c != null && c.userId != null;
    }

    void subscribe(WebSocketSession s, String dest) {
        Client c = clients.get(s.getId());
        if (c != null && dest != null && dest.length() < 128) c.topics.add(dest);
    }

    void unsubscribe(WebSocketSession s, String dest) {
        Client c = clients.get(s.getId());
        if (c != null) c.topics.remove(dest);
    }

    public int connections() {
        return clients.size();
    }

    /** Sends to every authenticated client subscribed to dest. */
    public void publish(String dest, Object body) {
        String frame = null;
        for (Client c : clients.values()) {
            if (c.userId == null || !c.topics.contains(dest) || !c.session.isOpen()) continue;
            if (frame == null) frame = frame(dest, body);
            if (frame == null) return;
            c.session.sendAsync(frame);
        }
    }

    /** Sends to the given user's subscribed sessions only. */
    public void sendToUser(String userId, String dest, Object body) {
        String frame = null;
        for (Client c : clients.values()) {
            if (!userId.equals(c.userId) || !c.topics.contains(dest) || !c.session.isOpen()) continue;
            if (frame == null) frame = frame(dest, body);
            if (frame == null) return;
            c.session.sendAsync(frame);
        }
    }

    String frame(String dest, Object body) {
        try {
            return json.writeValueAsString(Map.of("dest", dest, "body", body));
        } catch (Exception e) {
            log.warn("Cannot serialise message for {}: {}", dest, e.getMessage());
            return null;
        }
    }
}
