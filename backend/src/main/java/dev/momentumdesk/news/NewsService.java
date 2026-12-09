package dev.momentumdesk.news;

import dev.momentumdesk.config.AppConfig;
import dev.momentumdesk.market.SecDirectory;
import dev.momentumdesk.news.source.AdapterContext;
import dev.momentumdesk.news.source.NewsAdapter;
import dev.momentumdesk.news.source.NewsAdapter.Draft;
import dev.momentumdesk.news.source.NewsHttp;
import dev.momentumdesk.realtime.Hub;
import dev.momentumdesk.scanner.ScanCandidate;
import dev.momentumdesk.scanner.ScannerService;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Polls every enabled news adapter at its own interval (in parallel, on virtual threads), stores new items once
 * (by URL), tags them with tickers and pushes them to /topic/news.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class NewsService {
    private static final Logger log = LoggerFactory.getLogger(NewsService.class);
    private static final Duration CATALYST_WINDOW = Duration.ofHours(24);

    @Serdeable
    public record SourceStatus(String id, String name, String description, boolean enabled, String unavailable,
                               long intervalSeconds, Instant lastRun, Instant lastSuccess, String lastError,
                               int lastItems, long added) {}

    private static final class State {
        final AtomicBoolean running = new AtomicBoolean();
        final AtomicLong added = new AtomicLong();
        volatile Instant lastRun, lastSuccess;
        volatile String lastError;
        volatile int lastItems;
    }

    private final NewsRepository repo;
    private final AppConfig config;
    private final Hub hub;
    private final List<NewsAdapter> adapters;
    private final NewsSourceSettings settings;
    private final ApplicationEventPublisher<NewsStored> events;
    private final AdapterContext ctx;
    private final SecDirectory sec;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, NewsItem> latestBySymbol = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    public NewsService(NewsRepository repo, AppConfig config, Hub hub, List<NewsAdapter> adapters,
                       NewsSourceSettings settings, ApplicationEventPublisher<NewsStored> events, NewsHttp http,
                       SecDirectory sec, BeanProvider<ScannerService> scanner) {
        this.repo = repo;
        this.config = config;
        this.hub = hub;
        this.adapters = adapters.stream().sorted(Comparator.comparing(NewsAdapter::name)).toList();
        this.settings = settings;
        this.events = events;
        this.sec = sec;
        this.ctx = new AdapterContext() {
            @Override
            public NewsHttp http() {
                return http;
            }

            @Override
            public boolean known(String url) {
                return repo.existsByUrl(url);
            }

            @Override
            public SecDirectory sec() {
                return sec;
            }

            @Override
            public List<String> scannerSymbols() {
                return scanner.get().latest().stream().map(ScanCandidate::symbol).toList();
            }
        };
        for (NewsAdapter a : this.adapters) states.put(a.id(), new State());
    }

    @EventListener
    void warm(StartupEvent e) {
        repo.findByPublishedAtGreaterThan(Instant.now().minus(CATALYST_WINDOW)).forEach(this::index);
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }

    /** Newest catalyst (not a halt) for a symbol in the last 24 hours. */
    public Optional<NewsItem> latestFor(String symbol) {
        NewsItem n = latestBySymbol.get(symbol);
        if (n == null || n.publishedAt().isBefore(Instant.now().minus(CATALYST_WINDOW))) return Optional.empty();
        return Optional.of(n);
    }

    public List<NewsAdapter> adapters() {
        return adapters;
    }

    public boolean enabled(NewsAdapter a) {
        return !settings.disabled().contains(a.id());
    }

    public List<SourceStatus> statuses() {
        List<SourceStatus> out = new ArrayList<>();
        for (NewsAdapter a : adapters) {
            State s = states.get(a.id());
            out.add(new SourceStatus(a.id(), a.name(), a.description(), enabled(a), a.unavailableReason(),
                    a.interval().toSeconds(), s.lastRun, s.lastSuccess, s.lastError, s.lastItems, s.added.get()));
        }
        return out;
    }

    /** id → last error, for the system status page. */
    public Map<String, String> feedErrors() {
        Map<String, String> out = new TreeMap<>();
        for (NewsAdapter a : adapters) {
            State s = states.get(a.id());
            if (s.lastError != null && enabled(a)) out.put(a.name(), s.lastError);
        }
        return out;
    }

    private void index(NewsItem n) {
        if ("HALT".equals(n.kind())) return;
        for (String s : n.symbolList()) {
            latestBySymbol.merge(s, n, (a, b) -> a.publishedAt().isAfter(b.publishedAt()) ? a : b);
        }
    }

    @Scheduled(initialDelay = "10s", fixedDelay = "5s")
    void tick() {
        Instant now = Instant.now();
        for (NewsAdapter a : adapters) {
            State s = states.get(a.id());
            if (!enabled(a) || a.unavailableReason() != null) continue;
            if (s.lastRun != null && s.lastRun.plus(a.interval()).isAfter(now)) continue;
            if (!s.running.compareAndSet(false, true)) continue;
            s.lastRun = now;
            workers.execute(() -> run(a, s));
        }
    }

    /** Polls one adapter right away (admin "refresh"). */
    public void runNow(String id) {
        adapters.stream().filter(a -> a.id().equals(id)).findFirst().ifPresent(a -> {
            State s = states.get(a.id());
            if (s.running.compareAndSet(false, true)) {
                s.lastRun = Instant.now();
                workers.execute(() -> run(a, s));
            }
        });
    }

    private void run(NewsAdapter a, State s) {
        try {
            List<Draft> drafts = a.fetch(ctx);
            int added = 0;
            for (Draft d : drafts) if (save(a, d)) added++;
            s.lastItems = drafts.size();
            s.added.addAndGet(added);
            s.lastSuccess = Instant.now();
            s.lastError = null;
        } catch (Exception e) {
            s.lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.debug("News source {} failed: {}", a.id(), s.lastError);
        } finally {
            s.running.set(false);
        }
    }

    /**
     * Items pushed by a source (a live stream instead of a poll): same checks as polled ones (URL, same release from
     * another source), so an item from both the stream and the poll is stored, and rated by the AI, once.
     */
    public void ingest(NewsAdapter a, List<Draft> drafts) {
        if (!enabled(a)) return;
        State s = states.get(a.id());
        int added = 0;
        for (Draft d : drafts) {
            try {
                if (save(a, d)) added++;
            } catch (Exception e) {
                log.debug("News item from {} not stored: {}", a.id(), e.getMessage());
            }
        }
        s.added.addAndGet(added);
        s.lastSuccess = Instant.now();
    }

    /** Duplicate check and insert must not interleave between sources running in parallel. */
    private final Object saveLock = new Object();

    /** The earliest stored copy of the same release, if any (see {@link Duplicates}). */
    private Optional<NewsItem> sameRelease(String key, List<String> symbols, String sourceId, Instant published, long exceptId) {
        if (key == null) return Optional.empty();
        return repo.findSameTitle(key, published.minus(Duplicates.WINDOW), published.plus(Duplicates.WINDOW), exceptId).stream()
                .filter(o -> Duplicates.sameStory(key, symbols, sourceId, published,
                        Duplicates.key(o.title()), o.symbolList(), o.sourceId(), o.publishedAt()))
                .findFirst();
    }

    /**
     * The earliest stored item of another source that tells the same story in other words (a company's release and
     * a news service's version of it, see {@link Duplicates#rewrite}), if any.
     */
    private Optional<NewsItem> sameStoryReworded(String title, String kind, List<String> symbols, String sourceId,
                                                 Instant published, long exceptId) {
        if (!Duplicates.applies(kind) || symbols.isEmpty()) return Optional.empty();
        Duplicates.Headline me = new Duplicates.Headline(title, kind, symbols, sourceId, published);
        List<String> company = symbols.stream().map(s -> sec.byTicker(s).map(SecDirectory.Company::name).orElse("")).toList();
        return repo.findNearOtherSource(String.join(" ", symbols), sourceId, published.minus(Duplicates.REWRITE_WINDOW),
                        published.plus(Duplicates.REWRITE_WINDOW), exceptId).stream()
                .filter(o -> Duplicates.rewrite(me, new Duplicates.Headline(o.title(), o.kind(), o.symbolList(), o.sourceId(),
                        o.publishedAt()), company))
                .findFirst();
    }

    /**
     * Adds a later copy's tickers and text to the stored release instead of storing (and rating) it again. Tickers
     * only when they agree: a copy matched despite disagreeing tickers (another source) may carry wrong ones.
     */
    private NewsItem merge(NewsItem kept, List<String> symbols, String body) {
        LinkedHashSet<String> all = new LinkedHashSet<>(kept.symbolList());
        if (Duplicates.compatibleSymbols(kept.symbolList(), symbols)) all.addAll(symbols);
        String joined = NewsItem.joinSymbols(List.copyOf(all));
        boolean addBody = (kept.body() == null || kept.body().isEmpty()) && body != null && !body.isBlank();
        if (joined.equals(kept.symbols()) && !addBody) return kept;
        NewsItem m = new NewsItem(kept.id(), kept.source(), kept.sourceId(), kept.kind(), kept.title(), kept.url(), kept.summary(),
                addBody ? body : kept.body(), joined, kept.publishedAt(), kept.createdAt());
        repo.update(m);
        index(m);
        return m;
    }

    /**
     * After the upgrade: checks stored items once (oldest first) and merges copies of the same release into the first
     * one. Ratings of removed copies go with them; the kept item keeps its own.
     */
    // before the sources start polling (10 s)
    @Scheduled(initialDelay = "3s", fixedDelay = "1h")
    void keyStoredItems() {
        int merged = 0;
        for (List<NewsItem> batch; !(batch = repo.findUnkeyed(500)).isEmpty(); ) {
            for (NewsItem n : batch) {
                String key = Duplicates.key(n.title());
                synchronized (saveLock) {
                    Optional<NewsItem> other = sameRelease(key, n.symbolList(), n.sourceId(), n.publishedAt(), n.id())
                            .or(() -> sameStoryReworded(n.title(), n.kind(), n.symbolList(), n.sourceId(), n.publishedAt(), n.id()));
                    repo.setTitleKey(n.id(), key == null ? "" : key);
                    if (other.isPresent()) {
                        // keep the first stored copy (a newer one may have arrived before this check ran)
                        NewsItem keep = other.get().id() < n.id() ? other.get() : n;
                        NewsItem drop = keep == n ? other.get() : n;
                        merge(keep, drop.symbolList(), drop.body());
                        repo.deleteById(drop.id());
                        merged++;
                    }
                }
            }
        }
        if (merged > 0) log.info("Merged {} duplicate news item(s) published by several sources", merged);
    }

    private boolean save(NewsAdapter a, Draft d) {
        String url = d.url();
        if (url == null || url.isBlank() || url.length() > 1000 || d.title() == null || d.title().isBlank()) return false;
        // links end up in <a href>: only web links, never javascript:/data: URLs from a feed
        if (!url.regionMatches(true, 0, "https://", 0, 8) && !url.regionMatches(true, 0, "http://", 0, 7)) return false;
        if (repo.existsByUrl(url)) return false;
        Instant now = Instant.now();
        List<String> symbols = d.symbols().stream().map(x -> x.strip().toUpperCase(Locale.ROOT))
                .filter(x -> x.matches("[A-Z]{1,5}(\\.[A-Z])?")).distinct().toList();
        Instant published = d.published().isAfter(now) ? now : d.published();
        // older than the maximum age (e.g. a feed's archive, a backlog after downtime): not stored, not rated
        if (published.isBefore(now.minus(config.news().maxAge()))) return false;
        NewsItem n = new NewsItem(null, cut(a.name(), 64), a.id(), d.kind().name(), cut(d.title().strip(), 1000), url,
                d.summary() == null ? null : cut(d.summary(), 2000), d.body(), NewsItem.joinSymbols(symbols), published, null);
        String key = Duplicates.applies(n.kind()) ? Duplicates.key(n.title()) : null;
        String title = n.title(), kind = n.kind();
        synchronized (saveLock) {
            // the same release from another source (aggregators repeat the wire services): keep one, analyse it once
            Optional<NewsItem> first = sameRelease(key, symbols, a.id(), published, -1)
                    // or the same story in other words (e.g. Alpaca's version of a release another source delivered)
                    .or(() -> sameStoryReworded(title, kind, symbols, a.id(), published, -1));
            if (first.isPresent()) {
                merge(first.get(), symbols, d.body());
                return false;
            }
            try {
                n = repo.save(n);
            } catch (Exception e) {
                return false; // inserted concurrently by another source
            }
            // "" = checked, not distinctive enough (or not a release)
            repo.setTitleKey(n.id(), key == null ? "" : key);
        }
        index(n);
        hub.publish("/topic/news", NewsView.of(n, null));
        events.publishEvent(new NewsStored(n));
        return true;
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    /**
     * News older than the maximum age (app.news.max-age-hours, 72) is deleted, with its ratings, recordings and
     * notification marks (ON DELETE CASCADE); checked every 15 minutes, the first time right after startup.
     */
    @Scheduled(initialDelay = "30s", fixedDelay = "15m")
    void purge() {
        Instant before = Instant.now().minus(config.news().maxAge());
        int n = repo.deleteByPublishedAtLessThan(before);
        latestBySymbol.values().removeIf(x -> x.publishedAt().isBefore(before));
        if (n > 0) log.info("Deleted {} news items published before {}", n, before);
    }
}
