package dev.momentumdesk.watchlist;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class WatchlistChangeTest {
    @Test
    void percentSinceAdded() {
        assertEquals(10.0, WatchlistController.changePct(new BigDecimal("2.00"), 2.20));
        assertEquals(-25.0, WatchlistController.changePct(new BigDecimal("4.00"), 3.00));
        assertEquals(0.0, WatchlistController.changePct(new BigDecimal("3.08"), 3.08));
    }

    @Test
    void unknownWithoutBothPrices() {
        assertNull(WatchlistController.changePct(null, 3.0));
        assertNull(WatchlistController.changePct(new BigDecimal("3.00"), 0));
    }
}
