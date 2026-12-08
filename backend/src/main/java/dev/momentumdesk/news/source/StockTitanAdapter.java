package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * StockTitan republishes releases from GlobeNewswire, ACCESS Newswire, Business Wire, Newsfile and others (whose own
 * feeds are closed to automated readers or discontinued). The ticker is part of every link: /news/{TICKER}/...
 */
@Singleton
public class StockTitanAdapter extends RssAdapter {
    private static final Pattern TICKER_IN_URL = Pattern.compile("/news/([A-Z]{1,5}(?:\\.[A-Z])?)/");
    private static final Pattern TITLE_SUFFIX = Pattern.compile("\\s*\\|\\s*[A-Z.]{1,6} Stock News\\s*$");

    @Override
    public String id() {
        return "stocktitan";
    }

    @Override
    public String name() {
        return "StockTitan (GlobeNewswire, ACCESS Newswire, Business Wire, Newsfile)";
    }

    @Override
    public String description() {
        return "Latest 100 releases across the major wires; ticker taken from the link. New releases are read for the AI.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(60);
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.stocktitan.net/rss");
    }

    @Override
    protected int enrichLimit() {
        return 15;
    }

    @Override
    protected Draft toDraft(FeedParser.Entry e) {
        String title = TITLE_SUFFIX.matcher(FeedParser.decodeEntities(e.title())).replaceAll("").strip();
        List<String> symbols = new ArrayList<>();
        Matcher m = TICKER_IN_URL.matcher(e.link());
        if (m.find()) symbols.add(m.group(1));
        return new Draft(title, e.link().strip(), FeedParser.stripHtml(e.summary()), null, symbols,
                e.published() == null ? Instant.now() : e.published(), Kind.PRESS_RELEASE);
    }
}
