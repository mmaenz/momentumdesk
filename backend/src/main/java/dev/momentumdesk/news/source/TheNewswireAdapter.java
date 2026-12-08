package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

/** TheNewswire: Canadian small and micro caps, typically with "(OTCQB: XXXXF)" US tickers in the release. */
@Singleton
public class TheNewswireAdapter extends RssAdapter {
    @Override
    public String id() {
        return "thenewswire";
    }

    @Override
    public String name() {
        return "TheNewswire";
    }

    @Override
    public String description() {
        return "Small-cap releases (mining, tech, biotech) with OTC / NASDAQ tickers in the text.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(120);
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.thenewswire.com/rss");
    }
}
