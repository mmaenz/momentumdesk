package dev.momentumdesk.market;

import dev.momentumdesk.market.MarketModels.Bar;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecordedBarsTest {
    static Bar bar(String t, double c) {
        return new Bar(Instant.parse(t), c, c, c, c, 100, c);
    }

    @Test
    void recordedHistoryComesBeforeTheBrokersSession() {
        List<Bar> recorded = List.of(bar("2026-12-07T20:58:00Z", 1), bar("2026-12-07T20:59:00Z", 2),
                bar("2026-12-08T09:00:00Z", 9)); // overlaps the broker's session: the broker's bar wins
        List<Bar> broker = List.of(bar("2026-12-08T09:00:00Z", 3), bar("2026-12-08T09:01:00Z", 4));
        List<MarketController.ChartBar> out = MarketController.withRecorded(recorded, broker);
        assertEquals(List.of(1.0, 2.0, 3.0, 4.0), out.stream().map(MarketController.ChartBar::c).toList());
        assertEquals(java.util.Arrays.asList(true, true, null, null),
                out.stream().map(MarketController.ChartBar::recorded).toList(), "history marked, the broker's bars not");
    }

    @Test
    void recordedBarsCombineIntoLargerOnes() {
        List<Bar> five = List.of(
                new Bar(Instant.parse("2026-12-08T14:30:00Z"), 10, 11, 9.5, 10.5, 100, 10.2),
                new Bar(Instant.parse("2026-12-08T14:35:00Z"), 10.5, 12, 10.4, 11.8, 300, 11.4),
                new Bar(Instant.parse("2026-12-08T14:40:00Z"), 11.8, 11.9, 11, 11.2, 100, 11.5),
                new Bar(Instant.parse("2026-12-08T14:45:00Z"), 11.2, 11.3, 11.1, 11.25, 50, 11.2));
        List<Bar> q = MarketController.combine(five, java.time.Duration.ofMinutes(15));
        assertEquals(2, q.size());
        Bar a = q.getFirst();
        assertEquals(Instant.parse("2026-12-08T14:30:00Z"), a.t());
        assertEquals(10, a.o());
        assertEquals(12, a.h());
        assertEquals(9.5, a.l());
        assertEquals(11.2, a.c());
        assertEquals(500, a.v());
        assertEquals((10.2 * 100 + 11.4 * 300 + 11.5 * 100) / 500, a.vw(), 1e-9);
        assertEquals(Instant.parse("2026-12-08T14:45:00Z"), q.get(1).t());
    }

    @Test
    void withoutBrokerBarsTheRecordingIsShown() {
        List<Bar> recorded = List.of(bar("2026-12-07T20:58:00Z", 1));
        var onlyRecorded = MarketController.withRecorded(recorded, List.of());
        assertEquals(1, onlyRecorded.size());
        assertEquals(Boolean.TRUE, onlyRecorded.getFirst().recorded());
        List<Bar> broker = List.of(bar("2026-12-08T09:00:00Z", 3));
        var onlyBroker = MarketController.withRecorded(List.of(), broker);
        assertEquals(1, onlyBroker.size());
        assertNull(onlyBroker.getFirst().recorded());
    }
}
