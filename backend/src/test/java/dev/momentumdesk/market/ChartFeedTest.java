package dev.momentumdesk.market;

import dev.momentumdesk.market.MarketModels.Bar;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChartFeedTest {
    private static Bar bar(String t, double c) {
        return new Bar(Instant.parse(t), c, c, c, c, 100, c);
    }

    @Test
    void switchesToIexAtTheBarThatIsNotCompleteInSip() {
        Instant now = Instant.parse("2026-12-08T19:34:34Z"); // SIP allowed up to 19:18:34
        assertEquals(Instant.parse("2026-12-08T19:15:00Z"), AlpacaDataClient.sipBoundary(now, Duration.ofMinutes(5)));
        assertEquals(Instant.parse("2026-12-08T19:18:00Z"), AlpacaDataClient.sipBoundary(now, Duration.ofMinutes(1)));
        assertEquals(Instant.parse("2026-12-08T19:15:00Z"), AlpacaDataClient.sipBoundary(now, Duration.ofMinutes(15)));
        assertEquals(Instant.parse("2026-12-08T19:00:00Z"), AlpacaDataClient.sipBoundary(now, Duration.ofHours(1)));
    }

    @Test
    void takesSipBeforeTheBoundaryAndIexFromIt() {
        Instant boundary = Instant.parse("2026-12-08T19:15:00Z");
        List<Bar> sip = List.of(bar("2026-12-08T19:05:00Z", 1), bar("2026-12-08T19:10:00Z", 2),
                bar("2026-12-08T19:15:00Z", 99)); // incomplete in SIP: dropped
        List<Bar> iex = List.of(bar("2026-12-08T19:10:00Z", 98), bar("2026-12-08T19:15:00Z", 3),
                bar("2026-12-08T19:20:00Z", 4));
        List<Bar> out = AlpacaDataClient.merge(sip, iex, boundary);
        assertEquals(List.of(1.0, 2.0, 3.0, 4.0), out.stream().map(Bar::c).toList());
    }
}
