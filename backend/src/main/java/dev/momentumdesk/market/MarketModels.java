package dev.momentumdesk.market;

import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;

public final class MarketModels {
    private MarketModels() {}

    @Serdeable
    public record Bar(Instant t, double o, double h, double l, double c, long v, double vw) {}

    public record Mover(String symbol, double price, double percentChange) {}

    public record Active(String symbol, long volume, long tradeCount) {}

    @Serdeable
    public record Snapshot(String symbol, double lastPrice, Instant lastTradeTime, double bid, double ask,
                           Bar dailyBar, Bar prevDailyBar, Bar minuteBar) {}

    public record NewsArticle(String id, String headline, String summary, String url, String source,
                              List<String> symbols, Instant createdAt) {}

    @Serdeable
    public record Trade(String symbol, double price, long size, Instant time) {}
}
