package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

@Singleton
public class PrWebAdapter extends RssAdapter {
    @Override
    public String id() {
        return "prweb";
    }

    @Override
    public String name() {
        return "PRWeb";
    }

    @Override
    public String description() {
        return "PRWeb daily releases; mostly private companies, tickers when mentioned.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(300);
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.prweb.com/rss2/daily.xml");
    }
}
