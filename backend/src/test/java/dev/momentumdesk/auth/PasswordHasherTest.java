package dev.momentumdesk.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordHasherTest {
    @Test
    void hashesAndVerifies() {
        String h = PasswordHasher.hash("secret123");
        assertTrue(h.startsWith("pbkdf2$"));
        assertNotEquals(h, PasswordHasher.hash("secret123"), "salted");
        assertTrue(PasswordHasher.matches("secret123", h));
        assertFalse(PasswordHasher.matches("secret124", h));
        assertFalse(PasswordHasher.matches("x", "garbage"));
    }
}
