package dev.momentumdesk.journal;

import dev.momentumdesk.broker.BrokerModels.Fill;
import dev.momentumdesk.broker.BrokerModels.Side;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FifoMatcherTest {
    static Fill f(String id, String sym, Side side, int qty, String price, int minute) {
        return new Fill(id, sym, side, BigDecimal.valueOf(qty), new BigDecimal(price), Instant.parse("2026-03-02T14:30:00Z").plusSeconds(minute * 60L));
    }

    @Test
    void matchesPartialFillsFirstInFirstOut() {
        var r = FifoMatcher.match(List.of(
                f("b1", "ABCD", Side.BUY, 100, "5.00", 0),
                f("b2", "ABCD", Side.BUY, 100, "5.20", 1),
                f("s1", "ABCD", Side.SELL, 150, "5.50", 2),
                f("s2", "ABCD", Side.SELL, 50, "5.10", 3)));
        assertEquals(3, r.trips().size());
        var t0 = r.trips().get(0);
        assertEquals("b1>s1", t0.ref());
        assertEquals(0, t0.qty().compareTo(BigDecimal.valueOf(100)));
        assertEquals("LONG", t0.side());
        assertEquals("b2>s1", r.trips().get(1).ref());
        assertEquals(0, r.trips().get(1).qty().compareTo(BigDecimal.valueOf(50)));
        assertEquals("b2>s2", r.trips().get(2).ref());
        assertTrue(r.open().isEmpty());
    }

    @Test
    void handlesShortsAndOpenLots() {
        var r = FifoMatcher.match(List.of(
                f("s1", "XYZ", Side.SELL, 200, "8.00", 0),
                f("b1", "XYZ", Side.BUY, 300, "7.50", 5),   // covers 200 short, opens 100 long
                f("b2", "QQ", Side.BUY, 10, "3.00", 6)));
        assertEquals(1, r.trips().size());
        assertEquals("SHORT", r.trips().get(0).side());
        assertEquals(new BigDecimal("8.00"), r.trips().get(0).entryPrice());
        assertEquals(2, r.open().size());
    }
}
