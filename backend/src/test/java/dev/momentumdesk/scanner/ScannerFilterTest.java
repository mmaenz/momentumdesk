package dev.momentumdesk.scanner;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScannerFilterTest {
    static ScanCandidate c(String sym, double price, double change, Double relVol, Long flt, boolean news) {
        return new ScanCandidate(sym, null, price, price / (1 + change / 100), change, change, 1.0, 1_000_000, 100_000L,
                relVol, flt, "SEC", price, price * 0.8, true, null, news ? "News" : null, null, null,
                news ? Instant.now() : null, ScanCandidate.computeScore(change, relVol, flt, news, 1.0), Instant.now());
    }

    @Test
    void momentumPresetAppliesUserRange() {
        List<ScanCandidate> all = List.of(
                c("GOOD", 5, 40, 12.0, 5_000_000L, true),
                c("PRICEY", 45, 40, 12.0, 5_000_000L, true),
                c("BIGFLT", 5, 40, 12.0, 200_000_000L, true),
                c("SLOW", 5, 3, 12.0, 5_000_000L, true),
                c("NOFLT", 6, 25, 8.0, null, false));
        var rows = ScannerFilter.apply(all, ScanCriteria.defaults(), ScanPreset.MOMENTUM, 10);
        assertEquals(List.of("GOOD", "NOFLT"), rows.stream().map(r -> r.c().symbol()).toList());
        assertTrue(rows.get(0).recommended());
        assertEquals(5, rows.get(0).pillarCount());
        assertFalse(rows.get(1).pillars().lowFloat());

        var custom = new ScanCriteria(30, 50, 20_000_000, 5, 10, 0, false);
        assertEquals(List.of("PRICEY"), ScannerFilter.apply(all, custom, ScanPreset.MOMENTUM, 10).stream().map(r -> r.c().symbol()).toList());
    }

    @Test
    void scoreFavorsLowFloatAndNews() {
        assertTrue(ScanCandidate.computeScore(30, 10.0, 2_000_000L, true, 2.0)
                > ScanCandidate.computeScore(30, 10.0, 80_000_000L, false, 2.0));
    }

    @Test
    void priceRangeInEuroIsConvertedToUsd() {
        var eur = new dev.momentumdesk.profile.UserSettings(1L, new java.math.BigDecimal("2"), new java.math.BigDecimal("20"),
                new java.math.BigDecimal("20"), new java.math.BigDecimal("5"), new java.math.BigDecimal("10"), 100_000,
                false, true, false, false, new java.math.BigDecimal("100"), new java.math.BigDecimal("2"),
                new java.math.BigDecimal("0.20"), null, "EUR");
        ScanCriteria k = ScanCriteria.of(eur, 1.10);
        assertEquals(2.2, k.minPrice(), 1e-9);
        assertEquals(22.0, k.maxPrice(), 1e-9);
        assertEquals("EUR", dev.momentumdesk.profile.UserSettings.defaults(1L).currency());
    }
}
