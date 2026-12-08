package dev.momentumdesk.realtime;

import com.nimbusds.jwt.JWT;
import dev.momentumdesk.common.Json;
import io.micronaut.http.HttpRequest;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.security.token.jwt.validator.JsonWebTokenValidator;
import io.micronaut.security.token.jwt.validator.JwtAuthenticationFactory;
import io.micronaut.websocket.WebSocketSession;
import io.micronaut.websocket.annotation.OnClose;
import io.micronaut.websocket.annotation.OnMessage;
import io.micronaut.websocket.annotation.OnOpen;
import io.micronaut.websocket.annotation.ServerWebSocket;

import java.util.Map;

/**
 * Client → server frames:
 * {"type":"auth","token":"<jwt>"}, {"type":"subscribe","dest":"/topic/news"}, {"type":"unsubscribe","dest":"..."}
 */
@ServerWebSocket("/ws")
@Secured(SecurityRule.IS_ANONYMOUS)
public class HubSocket {
    private final Hub hub;
    private final JsonMapper json;
    private final JsonWebTokenValidator<JWT, HttpRequest<?>> validator;
    private final JwtAuthenticationFactory authFactory;

    public HubSocket(Hub hub, JsonMapper json, JsonWebTokenValidator<JWT, HttpRequest<?>> validator,
                     JwtAuthenticationFactory authFactory) {
        this.hub = hub;
        this.json = json;
        this.validator = validator;
        this.authFactory = authFactory;
    }

    @OnOpen
    public void onOpen(WebSocketSession session) {
        hub.open(session);
    }

    @OnMessage
    public void onMessage(String message, WebSocketSession session) {
        JsonNode m;
        try {
            m = json.readValue(message, JsonNode.class);
        } catch (Exception e) {
            return;
        }
        String type = Json.text(m, "type");
        if ("auth".equals(type)) {
            String token = Json.text(m, "token");
            var auth = token == null ? java.util.Optional.<io.micronaut.security.authentication.Authentication>empty()
                    : validator.validate(token, null).flatMap(authFactory::createAuthentication);
            if (auth.isPresent()) {
                hub.authenticate(session, auth.get().getName());
                session.sendAsync(hub.frame("/system", Map.of("type", "authenticated")));
            } else {
                session.sendAsync(hub.frame("/system", Map.of("type", "error", "message", "Unauthorized")));
                session.close();
            }
            return;
        }
        if (!hub.authenticated(session)) return;
        String dest = Json.text(m, "dest");
        if ("subscribe".equals(type)) hub.subscribe(session, dest);
        else if ("unsubscribe".equals(type)) hub.unsubscribe(session, dest);
    }

    @OnClose
    public void onClose(WebSocketSession session) {
        hub.close(session);
    }
}
