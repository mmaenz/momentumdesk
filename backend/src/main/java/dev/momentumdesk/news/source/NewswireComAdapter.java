package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

@Singleton
public class NewswireComAdapter extends RssAdapter {
    @Override
    public String id() {
        return "newswire-com";
    }

    @Override
    public String name() {
        return "Newswire.com";
    }

    @Override
    public String description() {
        return "Newswire.com newsroom; mostly private companies, tickers when mentioned.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(180);
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.newswire.com/newsroom/rss");
    }
}
