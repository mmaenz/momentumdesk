package dev.momentumdesk.ai;

import dev.momentumdesk.ai.RatingPriceFilter.Decision;
import dev.momentumdesk.ai.RatingPriceFilter.Range;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RatingPriceFilterTest {
    // scanner range 2-20 USD, widened by 10 %
    static final Range R = new Range(2 * 0.9, 20 * 1.1);

    @Test
    void rangeIsWidenedByTenPercentAndConverted() {
        Range r = new Range(2 * 1.1 * 0.9, 20 * 1.1 * 1.1); // EUR 2-20 at 1.10 USD/EUR
        assertEquals(1.98, r.min(), 1e-9);
        assertEquals(24.2, r.max(), 1e-9);
        assertTrue(R.contains(1.80));
        assertTrue(R.contains(22.0));
        assertFalse(R.contains(1.79));
        assertFalse(R.contains(22.01));
    }

    @Test
    void ratesWhenOneTickerIsInRange() {
        Decision d = RatingPriceFilter.decide(List.of("AAPL", "SMOL"), Map.of("AAPL", 230.0, "SMOL", 4.5), R);
        assertTrue(d.rate());
        assertEquals("SMOL", d.symbol());
    }

    @Test
    void skipsWhenAllKnownPricesAreOutside() {
        Decision d = RatingPriceFilter.decide(List.of("AAPL", "MSFT"), Map.of("AAPL", 230.0, "MSFT", 480.0), R);
        assertFalse(d.rate());
        assertEquals("AAPL", d.symbol());
        assertEquals(230.0, d.price());
        assertFalse(RatingPriceFilter.decide(List.of("PENY"), Map.of("PENY", 0.35), R).rate(), "below the range");
    }

    @Test
    void ratesWhenNoPriceIsKnown() {
        assertTrue(RatingPriceFilter.decide(List.of("FOREIGN"), Map.of(), R).rate());
        assertTrue(RatingPriceFilter.decide(List.of("X"), Map.of("X", 0.0), R).rate(), "0 = no quote");
        // one ticker without quote, the other outside: the known one decides
        assertFalse(RatingPriceFilter.decide(List.of("X", "AAPL"), Map.of("AAPL", 230.0), R).rate());
    }

    @Test
    void priceFallsBackToTheDailyClose() {
        Bar day = new Bar(Instant.now(), 5, 6, 4, 5.5, 1000, 5.2);
        assertEquals(7.1, RatingPriceFilter.price(new Snapshot("A", 7.1, Instant.now(), 0, 0, day, null, null)));
        assertEquals(5.5, RatingPriceFilter.price(new Snapshot("A", 0, null, 0, 0, day, null, null)));
        assertEquals(0, RatingPriceFilter.price(null));
    }
}
