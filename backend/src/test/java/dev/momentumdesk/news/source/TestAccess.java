package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;

import java.util.List;

/** Exposes package-private adapter logic to tests in other packages. */
public final class TestAccess {
    private TestAccess() {}

    public static NewsAdapter.Draft nasdaqHalt(FeedParser.Entry e) {
        return NasdaqHaltsAdapter.toDraft(e);
    }

    public static List<NewsAdapter.Draft> nyseHalts(String csv) {
        return NyseHaltsAdapter.parse(csv);
    }

    public static NewsAdapter.Draft stockTitan(FeedParser.Entry e) {
        return new StockTitanAdapter().toDraft(e);
    }

    public static NewsAdapter.Draft rss(FeedParser.Entry e) {
        return new BenzingaAdapter().toDraft(e);
    }

    public static boolean mentions(String text, String symbol) {
        return YahooFinanceAdapter.mentions(text, symbol);
    }
}
