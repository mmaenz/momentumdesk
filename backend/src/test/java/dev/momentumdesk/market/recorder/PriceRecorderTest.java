package dev.momentumdesk.market.recorder;

import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.market.recorder.PriceBarStore.Recording;
import dev.momentumdesk.news.NewsItem;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class PriceRecorderTest {
    /** Settings without a database: the defaults, or what a test sets. */
    static class Fixed extends RecorderSettings {
        final String tf;
        final int hours;

        Fixed(String tf, int hours) {
            super(null, null, tf, hours);
            this.tf = tf;
            this.hours = hours;
        }

        @Override
        public String timeframe() {
            return tf;
        }

        @Override
        public Duration retention() {
            return Duration.ofHours(hours);
        }
    }

    static NewsItem item(String kind, String symbols) {
        return new NewsItem(1L, "GlobeNewswire", "globenewswire", kind, "Acme wins contract", "https://x/1", null, null,
                symbols, Instant.now(), null);
    }

    @Test
    void neutralOrBetterPressReleasesStartARecording() {
        assertTrue(PriceRecorder.triggers(item("PRESS_RELEASE", ",ACME,"), 3));
        assertTrue(PriceRecorder.triggers(item("PRESS_RELEASE", ",ACME,"), 5));
        assertFalse(PriceRecorder.triggers(item("PRESS_RELEASE", ",ACME,"), 2), "negative");
        assertFalse(PriceRecorder.triggers(item("NEWS", ",ACME,"), 5), "news of another source");
        NewsItem alpaca = new NewsItem(2L, "Alpaca News", "alpaca", "NEWS", "Acme wins contract", "https://x/2", null, null,
                ",ACME,", Instant.now(), null);
        assertTrue(PriceRecorder.triggers(alpaca, 3), "Alpaca news counts like a release");
        assertFalse(PriceRecorder.triggers(alpaca, 2));
        assertFalse(PriceRecorder.triggers(item("PRESS_RELEASE", ""), 5), "no ticker");
    }

    @Test
    void fetchStartsBeforeTheReleaseThenRepeatsTheLastBar() {
        PriceRecorder r = new PriceRecorder(null, new Fixed("5Min", 96), null, null, true, 24, 120);
        Instant release = Instant.now().minus(Duration.ofHours(1));
        assertEquals(release.minus(Duration.ofMinutes(120)),
                r.from(new Recording("ACME", 1L, release, release.plus(Duration.ofHours(24)), null)));
        Instant synced = Instant.now().minus(Duration.ofMinutes(1));
        assertEquals(synced.minus(Duration.ofMinutes(5)),
                r.from(new Recording("ACME", 1L, release, release.plus(Duration.ofHours(24)), synced)), "one 5-minute bar");
        PriceRecorder oneMin = new PriceRecorder(null, new Fixed("1Min", 96), null, null, true, 24, 120);
        assertEquals(synced.minus(Duration.ofMinutes(2)),
                oneMin.from(new Recording("ACME", 1L, release, release.plus(Duration.ofHours(24)), synced)), "at least 2 minutes");
    }

    @Test
    void fetchNeverReachesPastTheExpiry() {
        PriceRecorder r = new PriceRecorder(null, new Fixed("5Min", 96), null, null, true, 24, 120);
        Instant release = Instant.now().minus(Duration.ofDays(6));
        Instant from = r.from(new Recording("ACME", 1L, release, Instant.now(), null));
        assertTrue(from.isAfter(Instant.now().minus(Duration.ofHours(96)).minusSeconds(5)));
    }

    @Test
    void defaultsAreFiveMinutesAndNinetySixHours() {
        RecorderSettings s = new RecorderSettings(null, null, "bogus", 96);
        assertEquals(Duration.ofMinutes(5), RecorderSettings.LENGTH.get("5Min"));
        assertThrows(ApiException.class, () -> s.set("2Min", 96));
        assertThrows(ApiException.class, () -> s.set("5Min", 0));
        assertThrows(ApiException.class, () -> s.set("5Min", RecorderSettings.MAX_HOURS + 1));
    }
}
