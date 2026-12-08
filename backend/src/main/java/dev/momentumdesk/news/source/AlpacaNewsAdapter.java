package dev.momentumdesk.news.source;

import dev.momentumdesk.market.AlpacaDataClient;
import dev.momentumdesk.market.MarketModels.NewsArticle;
import dev.momentumdesk.news.FeedParser;
import io.micronaut.context.BeanProvider;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Alpaca's news API (Benzinga newsroom, includes Business Wire / GlobeNewswire releases), tagged by Alpaca. */
@Singleton
public class AlpacaNewsAdapter implements NewsAdapter {
    private final AlpacaDataClient alpaca;
    /** lazy: the stream itself needs this adapter (and is not there in the setup command) */
    private final BeanProvider<AlpacaNewsStream> stream;
    private Instant since = Instant.now().minus(Duration.ofHours(24));

    public AlpacaNewsAdapter(AlpacaDataClient alpaca, BeanProvider<AlpacaNewsStream> stream) {
        this.alpaca = alpaca;
        this.stream = stream;
    }

    private boolean streaming() {
        return stream.isPresent() && stream.get().live();
    }

    @Override
    public String id() {
        return "alpaca";
    }

    @Override
    public String name() {
        return "Alpaca news API (Benzinga)";
    }

    @Override
    public String description() {
        String s = stream.isPresent() ? stream.get().status() : "off";
        return "Real-time news with tickers assigned by the provider; needs the Alpaca market-data key. Live stream: " + s
                + (streaming() ? " (polling only backfills, every 5 min)" : "") + ".";
    }

    @Override
    public Duration interval() {
        // while the live stream delivers, the poll only fills gaps (reconnects, missed messages)
        return streaming() ? Duration.ofMinutes(5) : Duration.ofSeconds(45);
    }

    @Override
    public String unavailableReason() {
        return alpaca.configured() ? null : "needs an Alpaca API key (Settings → API keys)";
    }

    /** Benzinga summaries may carry HTML, sometimes written as entities (&lt;a …&gt;): decode first, then strip. */
    static String summary(String s) {
        return FeedParser.stripHtml(FeedParser.decodeEntities(s));
    }

    @Override
    public synchronized List<Draft> fetch(AdapterContext ctx) {
        Instant started = Instant.now();
        List<Draft> out = new ArrayList<>();
        for (NewsArticle a : alpaca.news(since, 50)) {
            if (a.url() == null || a.headline() == null) continue;
            out.add(new Draft(FeedParser.decodeEntities(a.headline()), a.url(), summary(a.summary()), null,
                    a.symbols(), a.createdAt() == null ? Instant.now() : a.createdAt(), Kind.NEWS));
        }
        // overlap: stories already stored (by the stream or the last poll) are skipped by URL
        since = started.minus(Duration.ofMinutes(2));
        return out;
    }
}
