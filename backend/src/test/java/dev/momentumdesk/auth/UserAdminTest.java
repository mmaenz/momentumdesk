package dev.momentumdesk.auth;

import dev.momentumdesk.system.UserAdminCommandAccess;
import io.micronaut.http.HttpRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UserAdminTest {

    @Test
    void onlyPasswordChangeWhileRequired() {
        assertTrue(TokenVersionValidator.allowedDuringPasswordChange(HttpRequest.POST("/api/profile/password", "")));
        assertTrue(TokenVersionValidator.allowedDuringPasswordChange(HttpRequest.POST("/api/auth/logout", "")));
        assertTrue(TokenVersionValidator.allowedDuringPasswordChange(HttpRequest.GET("/api/profile")));
        assertFalse(TokenVersionValidator.allowedDuringPasswordChange(HttpRequest.GET("/api/journal")));
        assertFalse(TokenVersionValidator.allowedDuringPasswordChange(HttpRequest.POST("/api/brokers/1/orders", "")));
        assertFalse(TokenVersionValidator.allowedDuringPasswordChange(null)); // WebSocket
    }

    @Test
    void resetEndsSessionsAndRequiresChange() {
        User u = new User(1L, "ann", "ann@example.com", "h", "Ann", "USER", "Europe/Berlin", false, 3, null,
                "salt", "wrapped", false);
        User reset = u.withPasswordReset("h2", true);
        assertTrue(reset.mustChangePassword());
        assertEquals(4, reset.tokenVersion());
        // the data key cannot survive a reset; the user is told to re-enter broker keys
        assertNull(reset.credKey());
        assertNull(reset.credSalt());
        assertTrue(reset.credentialsNotice());
        assertFalse(u.withPasswordReset("h2", false).credentialsNotice());
        User changed = reset.withPasswordHash("h3");
        assertFalse(changed.mustChangePassword());
        assertEquals(5, changed.tokenVersion());
        assertTrue(User.create("bob", "b@x.de", "h", "Bob", "USER", true).mustChangePassword());
    }

    @Test
    void newUserValidation() {
        Map<String, String> ok = Map.of("username", "ann.k", "email", "ann@example.com", "displayName", "Ann",
                "role", "USER", "password", "Ab1?Ab1?Ab1?Ab1?Ab1?Ab1?");
        assertTrue(UserAdminCommandAccess.validateNew(ok).isEmpty());
        assertFalse(UserAdminCommandAccess.validateNew(Map.of("username", "a", "email", "x", "displayName", "",
                "role", "ROOT", "password", "short")).size() < 5);
    }
}
