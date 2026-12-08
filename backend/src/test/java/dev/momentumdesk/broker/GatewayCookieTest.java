package dev.momentumdesk.broker;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class GatewayCookieTest {
    @Test
    void cookieNamesTheUserAndCannotBeForged() {
        IbkrGatewayController c = new IbkrGatewayController(null, null, 4218);
        String ok = c.sign(5L, Instant.now().plusSeconds(60));
        assertEquals(5L, c.verify(ok));
        // another user id with the same signature
        assertNull(c.verify(ok.replaceFirst("^5\\.", "6.")));
        assertNull(c.verify(c.sign(5L, Instant.now().minusSeconds(1)))); // expired
        assertNull(c.verify("garbage"));
        assertNull(c.verify(null));
        // a cookie from another server process (other key) is rejected
        assertNull(new IbkrGatewayController(null, null, 4218).verify(ok));
    }
}
