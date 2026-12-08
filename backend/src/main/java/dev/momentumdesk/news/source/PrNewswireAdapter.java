package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

/** PR Newswire (Cision US). The feed snippets carry no ticker, so new releases are opened to find it. */
@Singleton
public class PrNewswireAdapter extends RssAdapter {
    @Override
    public String id() {
        return "prnewswire";
    }

    @Override
    public String name() {
        return "PR Newswire";
    }

    @Override
    public String description() {
        return "All US releases; each new release page is read to find \"(NASDAQ: XYZ)\" style tickers.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(60);
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.prnewswire.com/rss/news-releases-list.rss",
                "https://www.prnewswire.com/rss/financial-services-latest-news/financial-services-latest-news-list.rss",
                "https://www.prnewswire.com/rss/health-latest-news/health-latest-news-list.rss");
    }

    @Override
    protected int enrichLimit() {
        return 40;
    }
}
