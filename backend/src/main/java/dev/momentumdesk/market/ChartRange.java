package dev.momentumdesk.market;

import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.market.MarketModels.Bar;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** How far back each chart timeframe looks, shared by all market data sources. */
public final class ChartRange {
    private ChartRange() {}

    public static final Map<String, Duration> TIMEFRAMES = Map.of(
            "1Min", Duration.ofDays(1), "5Min", Duration.ofDays(5), "15Min", Duration.ofDays(10),
            "1Hour", Duration.ofDays(30), "1Day", Duration.ofDays(365));

    public static Duration lookback(String timeframe) {
        Duration back = TIMEFRAMES.get(timeframe);
        if (back == null) throw ApiException.badRequest("timeframe must be one of " + TIMEFRAMES.keySet());
        return back;
    }

    /**
     * Fetches bars from {@code start}. 1Min starts at 4:00 ET of the latest session (further back on weekends and
     * early mornings) and keeps only the latest session's bars.
     */
    public static List<Bar> bars(String timeframe, BiFunction<Instant, String, List<Bar>> fetch) {
        Duration back = lookback(timeframe);
        Instant start;
        if (timeframe.equals("1Min")) {
            start = MarketClock.startOfDay(MarketClock.today()).plus(Duration.ofHours(4));
            if (Instant.now().isBefore(start.plus(Duration.ofMinutes(5)))) start = start.minus(Duration.ofDays(4));
        } else {
            start = Instant.now().minus(back);
        }
        List<Bar> bars = fetch.apply(start, timeframe);
        return timeframe.equals("1Min") ? latestSession(bars) : bars;
    }

    public static List<Bar> latestSession(List<Bar> bars) {
        if (bars.isEmpty()) return bars;
        LocalDate last = MarketClock.dateOf(bars.getLast().t());
        return bars.stream().filter(b -> MarketClock.dateOf(b.t()).equals(last)).toList();
    }
}
