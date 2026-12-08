package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

/** Cision Canada (newswire.ca, formerly CNW): Canadian issuers, many cross-listed on NASDAQ / NYSE / OTC. */
@Singleton
public class CisionCanadaAdapter extends RssAdapter {
    @Override
    public String id() {
        return "cision-canada";
    }

    @Override
    public String name() {
        return "Cision Canada (CNW)";
    }

    @Override
    public String description() {
        return "Canadian releases; pages are read to find US listings (NASDAQ, NYSE, OTC).";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(90);
    }

    @Override
    protected List<String> feedUrls() {
        return List.of("https://www.newswire.ca/rss/news-releases-list.rss");
    }

    @Override
    protected int enrichLimit() {
        return 20;
    }
}
