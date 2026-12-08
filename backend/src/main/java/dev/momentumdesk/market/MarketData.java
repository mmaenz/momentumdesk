package dev.momentumdesk.market;

import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;

import java.util.List;
import java.util.Optional;

/** Chart bars and quotes from one market (a broker account's own data connection). */
public interface MarketData {
    /** Bars for a chart timeframe (see {@link ChartRange#TIMEFRAMES}), oldest first, prices in USD. */
    List<Bar> bars(String symbol, String timeframe);

    /** Last trade, bid/ask and today's / previous day's bar, as far as the market provides them. */
    Optional<Snapshot> snapshot(String symbol);
}
