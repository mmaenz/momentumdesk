package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

/** Benzinga's public RSS; articles mark tickers with data-ticker="XYZ". */
@Singleton
public class BenzingaAdapter extends RssAdapter {
    @Override
    public String id() {
        return "benzinga";
    }

    @Override
    public String name() {
        return "Benzinga";
    }

    @Override
    public String description() {
        return "Benzinga headlines (public RSS); tickers from the article markup.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(60);
    }

    @Override
    protected Kind kind() {
        return Kind.NEWS;
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.benzinga.com/feed");
    }
}
