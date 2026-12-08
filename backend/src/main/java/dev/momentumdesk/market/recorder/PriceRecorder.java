package dev.momentumdesk.market.recorder;

import dev.momentumdesk.ai.NewsRated;
import dev.momentumdesk.realtime.Hub;
import io.micronaut.serde.annotation.Serdeable;
import dev.momentumdesk.market.AlpacaDataClient;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.recorder.PriceBarStore.Recording;
import dev.momentumdesk.news.NewsItem;
import dev.momentumdesk.news.source.NewsAdapter.Kind;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Records prices (bars in the admin's timeframe, default 5 minutes, see {@link RecorderSettings}) of every symbol with a fresh press release or Alpaca news item rated neutral or better (score 3+), whether or
 * not anyone is signed in, so the chart can later be scrolled back over what happened. Bars come from Alpaca's
 * REST API with the instance-wide data keys, once a minute in one request for all symbols. On the free plan the
 * stored bars are the whole market's (SIP) up to 16 minutes ago, plus IEX bars for the latest minutes that the SIP
 * bars replace once they are old enough (IEX alone sees only a few percent of the trades, almost none before the
 * open). A recording starts
 * {@code app.recorder.minutes-before} before the release and lasts {@code app.recorder.hours} (96) for every user,
 * whether or not anyone views the item (each item has its own window; a symbol is recorded while one of its items' runs). Stored bars expire
 * after the admin's expiry (default 96 hours), deleted inside the database (see {@link PriceBarStore}).
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class PriceRecorder {
    private static final Logger log = LoggerFactory.getLogger(PriceRecorder.class);
    static final int MIN_SCORE = 3;
    /** symbols per bars request */
    private static final int BATCH = 100;
    /** each fetch repeats the last minutes: the newest bar may still have been forming */
    private static final Duration OVERLAP = Duration.ofMinutes(2);
    /** further behind than this, a symbol is fetched on its own (backfill) */
    private static final Duration CAUGHT_UP = Duration.ofMinutes(15);
    /** backfills per minute, to stay well inside Alpaca's request limit */
    private static final int BACKFILLS_PER_RUN = 10;

    /** pushed when news items start or stop being recorded: {newsIds, state} */
    public static final String DEST = "/topic/recordings";

    @Serdeable
    public record Change(List<Long> newsIds, String state) {}

    private final PriceBarStore store;
    private final RecorderSettings settings;
    private final Hub hub;
    private final AlpacaDataClient data;
    private final boolean enabled;
    private final Duration duration;
    private final Duration before;

    public PriceRecorder(PriceBarStore store, RecorderSettings settings, AlpacaDataClient data, Hub hub,
                         @Value("${app.recorder.enabled:true}") boolean enabled,
                         @Value("${app.recorder.hours:96}") int hours,
                         @Value("${app.recorder.minutes-before:120}") int minutesBefore) {
        this.store = store;
        this.settings = settings;
        this.data = data;
        this.hub = hub;
        this.enabled = enabled;
        this.duration = Duration.ofHours(Math.max(1, hours));
        this.before = Duration.ofMinutes(Math.max(0, minutesBefore));
    }

    /** Alpaca's news (Benzinga): company news like a release, often the first to report it. */
    static final String ALPACA_NEWS = "alpaca";

    /**
     * True when a rated item starts a recording: a press release or an Alpaca news item, neutral or better. (A story
     * that came from several sources is stored, and rated, once: see Duplicates.)
     */
    static boolean triggers(NewsItem item, int score) {
        boolean counts = Kind.PRESS_RELEASE.name().equals(item.kind())
                || (Kind.NEWS.name().equals(item.kind()) && ALPACA_NEWS.equals(item.sourceId()));
        return score >= MIN_SCORE && counts && !item.symbolList().isEmpty();
    }

    @EventListener
    void rated(NewsRated e) {
        if (!enabled || !triggers(e.item(), e.score())) return;
        Instant published = e.item().publishedAt();
        Instant until = published.plus(duration);
        if (until.isBefore(Instant.now().minus(settings.retention()))) return; // all of it would be expired already
        boolean started = false;
        for (String symbol : e.item().symbolList()) {
            try {
                store.track(symbol, e.item().id(), published, until);
                started = true;
                log.info("Recording prices of {} until {} ({} rated {})", symbol, until, e.item().kind(), e.score());
            } catch (Exception ex) {
                log.warn("Could not start recording {}: {}", symbol, ex.getMessage());
            }
        }
        if (started && until.isAfter(Instant.now())) publish(List.of(e.item().id()), PriceBarStore.RECORDING);
    }

    private void publish(List<Long> newsIds, String state) {
        if (!newsIds.isEmpty()) hub.publish(DEST, new Change(newsIds, state));
    }

    @Scheduled(initialDelay = "20s", fixedDelay = "60s")
    void record() {
        if (!enabled || !data.configured()) return;
        List<Recording> todo;
        try {
            todo = store.pending();
        } catch (Exception e) {
            log.warn("Price recorder: {}", e.getMessage());
            return;
        }
        if (todo.isEmpty()) return;
        // complete bars: the history feed (SIP), which free plans may query up to 16 minutes ago
        String feed = data.historyFeed();
        Instant end = data.endFor(feed); // null = up to now
        Instant upTo = end == null ? Instant.now() : end;
        List<Recording> current = new ArrayList<>(), behind = new ArrayList<>();
        for (Recording r : todo) {
            if (r.syncedUntil() != null && r.syncedUntil().isAfter(upTo.minus(CAUGHT_UP))) current.add(r);
            else behind.add(r);
        }
        for (int i = 0; i < current.size(); i += BATCH) {
            fetch(current.subList(i, Math.min(current.size(), i + BATCH)), feed, end, upTo, null);
        }
        // the latest minutes from the realtime feed (IEX), until the complete bars reach them
        String live = data.barFeed();
        if (end != null && !live.equals(feed) && data.endFor(live) == null) {
            // from the start of the bar the complete data ends in (aligned like Alpaca's bars, to UTC multiples)
            long len = settings.barLength().toMillis();
            Instant liveFrom = Instant.ofEpochMilli(end.toEpochMilli() / len * len);
            List<Recording> recent = todo.stream()
                    .filter(r -> r.until().isAfter(liveFrom) && r.since().minus(before).isBefore(Instant.now()))
                    .toList();
            for (int i = 0; i < recent.size(); i += BATCH) {
                fetch(recent.subList(i, Math.min(recent.size(), i + BATCH)), live, null, null, liveFrom);
            }
        }
        // the oldest gaps first; the rest follow in the next minutes
        behind.sort(Comparator.comparing(r -> r.syncedUntil() == null ? Instant.EPOCH : r.syncedUntil()));
        for (Recording r : behind.subList(0, Math.min(behind.size(), BACKFILLS_PER_RUN))) {
            fetch(List.of(r), feed, end, upTo, null);
        }
    }

    /** The database's expiry matches the setting (also after PRICE_RECORDER_RETENTION_HOURS changed). */
    @EventListener
    void started(StartupEvent e) {
        try {
            store.applyRetention(settings.retention());
        } catch (Exception ex) {
            log.warn("Price recorder: could not set the expiry: {}", ex.getMessage());
        }
    }

    /** First time to fetch for a recording. */
    Instant from(Recording r) {
        Instant oldest = Instant.now().minus(settings.retention());
        // overlap: the newest bar may still have been forming (at least one bar)
        Duration overlap = settings.barLength().compareTo(OVERLAP) > 0 ? settings.barLength() : OVERLAP;
        Instant start = r.syncedUntil() != null ? r.syncedUntil().minus(overlap) : r.since().minus(before);
        return start.isBefore(oldest) ? oldest : start;
    }

    /**
     * Fetches and stores the bars of a group of recordings. liveFrom null: complete bars up to {@code upTo}, which
     * then counts as stored; otherwise realtime bars from liveFrom on, which the complete ones replace later.
     */
    private void fetch(List<Recording> group, String feed, Instant end, Instant upTo, Instant liveFrom) {
        Instant start = liveFrom != null ? liveFrom
                : group.stream().map(this::from).min(Comparator.naturalOrder()).orElseThrow();
        if (upTo != null && !start.isBefore(upTo)) return;
        List<String> symbols = group.stream().map(Recording::symbol).toList();
        Map<String, List<Bar>> got;
        try {
            got = data.bars(symbols, settings.timeframe(), start, end, feed);
        } catch (Exception e) {
            log.warn("Price recorder: bars for {} failed: {}", symbols.size() == 1 ? symbols.getFirst() : symbols.size() + " symbols", e.getMessage());
            return;
        }
        for (Recording r : group) {
            Instant first = liveFrom != null && liveFrom.isAfter(r.since().minus(before)) ? liveFrom : r.since().minus(before);
            // (a bar starting before the release window still holds its first minutes)
            Instant firstBar = first.minus(settings.barLength());
            List<Bar> bars = got.getOrDefault(r.symbol(), List.of()).stream()
                    .filter(b -> b.t() != null && b.t().isAfter(firstBar) && b.t().isBefore(r.until()))
                    .toList();
            try {
                store.save(r.symbol(), settings.timeframe(), bars, settings.retention());
                if (liveFrom == null) store.synced(r.symbol(), upTo.isAfter(r.until()) ? r.until() : upTo);
            } catch (Exception e) {
                log.warn("Price recorder: storing {} failed: {}", r.symbol(), e.getMessage());
            }
        }
    }

    @Scheduled(initialDelay = "5m", fixedDelay = "1h")
    void purge() {
        try {
            int deleted = store.purge();
            if (deleted > 0) log.info("Price recorder: {} expired bars deleted", deleted);
        } catch (Exception e) {
            log.warn("Price recorder purge failed: {}", e.getMessage());
        }
    }
}
