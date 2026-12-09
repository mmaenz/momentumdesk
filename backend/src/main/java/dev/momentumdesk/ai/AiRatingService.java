package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;
import dev.momentumdesk.news.NewsRepository;
import dev.momentumdesk.news.source.Articles;
import dev.momentumdesk.news.source.NewsHttp;
import dev.momentumdesk.realtime.Hub;
import dev.momentumdesk.scanner.ScanCandidate;
import dev.momentumdesk.scanner.ScannerService;
import dev.momentumdesk.system.SetupCommand;
import dev.momentumdesk.watchlist.WatchlistItem;
import dev.momentumdesk.watchlist.WatchlistRepository;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.annotation.Requires;
import io.micronaut.json.JsonMapper;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Rates news with AI. A background sweep per user picks unrated, ticker-tagged items of the user's scope from the last
 * hours (newest first). Ratings are shared: each item is rated once and everyone sees it (/topic/news-ratings).
 * A sweep may use the user's own services and every service another user shares; the instance's rotation (admin,
 * {@link AiRotation}) decides: ROUND_ROBIN = one fair rotation over all of them (weighted by remaining quota), FAILOVER
 * = own services first, then the shared ones. Each rating counts against the service's own limits and its owner's daily
 * limit (rated_by = owner; the owner's key pays).
 * A service that hits a rate limit, rejects its key or is down is paused for a while and the item goes to the next one,
 * so free tiers and per-minute quotas of several providers add up.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class AiRatingService {
    private static final Logger log = LoggerFactory.getLogger(AiRatingService.class);
    /**
     * How far back unrated items are still rated: newest first, so a backlog (e.g. after downtime) is worked off once
     * the fresh news is done, within the daily limits. app.ai.rating-backlog-hours (12), at most app.news.max-age-hours (72).
     */
    private final Duration window;
    /** older news is never rated (app.news.max-age-hours) */
    private final Duration maxAge;
    static final int PER_SWEEP = 6;
    /** waits before retrying an overloaded service; after the last one the service is paused briefly */
    static final Duration[] OVERLOAD_RETRIES = {Duration.ofSeconds(3), Duration.ofSeconds(8)};

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new AiException(AiException.Kind.UNAVAILABLE, "interrupted");
        }
    }
    public static final String DEST = "/user/queue/news-ratings";
    /** shared ratings go to everyone */
    public static final String SHARED_DEST = "/topic/news-ratings";
    static final String ALL_PAUSED = "All AI services are paused or at their daily limit; rating continues when one is free again";

    private final AiSettingsStore store;
    private final UserAiSettingsRepository settingsRepo;
    private final NewsRatingRepository ratings;
    private final NewsRepository news;
    private final List<RatingClient> clients;
    private final JsonMapper json;
    private final Hub hub;
    private final ApplicationEventPublisher<NewsRated> events;
    private final NewsHttp http;
    private final WatchlistRepository watchlist;
    private final BeanProvider<ScannerService> scanner;
    /** per AI service (connection id) */
    private final Map<Long, Instant> pausedUntil = new ConcurrentHashMap<>();
    private final Map<Long, AtomicBoolean> running = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    /** items some user's AI is rating right now for everyone (shared mode): nobody else starts on them */
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();
    private final AiRotation rotation;
    private final dev.momentumdesk.auth.UserRepository users;
    private final AiUsageTracker usage;
    private final RatingPriceFilter priceFilter;

    public AiRatingService(AiSettingsStore store, UserAiSettingsRepository settingsRepo, NewsRatingRepository ratings,
                           NewsRepository news, List<RatingClient> clients, JsonMapper json, Hub hub, NewsHttp http,
                           WatchlistRepository watchlist, BeanProvider<ScannerService> scanner, AiRotation rotation, AiUsageTracker usage,
                           @Value("${app.ai.rating-backlog-hours:12}") int backlogHours,
                           @Value("${app.news.max-age-hours:72}") int newsMaxAgeHours,
                           ApplicationEventPublisher<NewsRated> events, RatingPriceFilter priceFilter,
                           dev.momentumdesk.auth.UserRepository users) {
        this.users = users;
        this.events = events;
        this.priceFilter = priceFilter;
        this.maxAge = Duration.ofHours(Math.max(1, newsMaxAgeHours));
        this.window = Duration.ofHours(Math.max(1, Math.min(backlogHours, newsMaxAgeHours)));
        this.rotation = rotation;
        this.usage = usage;
        this.store = store;
        this.settingsRepo = settingsRepo;
        this.ratings = ratings;
        this.news = news;
        this.clients = clients;
        this.json = json;
        this.hub = hub;
        this.http = http;
        this.watchlist = watchlist;
        this.scanner = scanner;
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }

    public static Instant startOfDayUtc() {
        return LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    public long usedToday(Long userId) {
        return ratings.countByRatedByAndCreatedAtGreaterThan(userId, startOfDayUtc());
    }

    public long usedToday(AiConnection c) {
        return ratings.countByAiProviderIdAndCreatedAtGreaterThan(c.id(), startOfDayUtc());
    }

    public Instant pausedUntil(AiConnection c) {
        Instant until = pausedUntil.get(c.id());
        return until != null && until.isAfter(Instant.now()) ? until : null;
    }

    /** A service was changed: use it again right away and forget what was learned about its quota. */
    public void reset(Long connectionId) {
        pausedUntil.remove(connectionId);
        usage.forget(connectionId);
    }

    public AiUsageTracker.Usage usage(AiConnection c) {
        return usage.usage(c);
    }

    private boolean available(AiConnection c) {
        if (!c.enabled() || c.providerEnum() == AiProvider.NONE || pausedUntil(c) != null) return false;
        if (usage.usage(c).exhausted()) return false;
        // the owner's daily limit over all their services (their key pays, also for other users' runs)
        return usedToday(c.userId()) < store.get(c.userId()).dailyLimit();
    }

    /** Why a service is not used right now (for the list of shared services), or null if it is. */
    public String unavailableReason(AiConnection c) {
        if (!c.enabled()) return "off";
        Instant paused = pausedUntil(c);
        if (paused != null) return "paused until " + paused;
        AiUsageTracker.Usage u = usage.usage(c);
        if (u.exhausted()) return u.text() != null ? u.text() : "quota used up";
        if (usedToday(c.userId()) >= store.get(c.userId()).dailyLimit()) return "owner's daily limit reached";
        return null;
    }

    /** one rotation state for the whole instance: every sweep takes the next turn of the same rotation */
    private static final long INSTANCE = 0L;

    /** The services to try for the next item, in order: the chosen one, then the others as fallbacks. */
    List<AiConnection> order(List<AiConnection> all) {
        List<AiConnection> free = all.stream().filter(this::available).toList();
        return usage.order(INSTANCE, rotation.roundRobin(), free);
    }

    @Scheduled(initialDelay = "30s", fixedDelay = "15s")
    void sweep() {
        // every user with automatic rating on (the default, also without stored settings): they may have no AI of
        // their own and use the shared ones
        Map<Long, UserAiSettings> stored = new HashMap<>();
        settingsRepo.findAll().forEach(s -> stored.put(s.userId(), s));
        List<UserAiSettings> todo = new ArrayList<>();
        for (dev.momentumdesk.auth.User u : users.findAll()) {
            UserAiSettings s = stored.getOrDefault(u.id(), UserAiSettings.defaults(u.id()));
            if (s.autoRate()) todo.add(s);
        }
        for (UserAiSettings s : todo) {
            AtomicBoolean flag = running.computeIfAbsent(s.userId(), k -> new AtomicBoolean());
            if (!flag.compareAndSet(false, true)) continue;
            workers.execute(() -> {
                try {
                    sweepUser(s);
                } catch (Exception e) {
                    log.warn("AI rating sweep for user {} failed: {}", s.userId(), e.getMessage());
                } finally {
                    flag.set(false);
                }
            });
        }
    }

    private void sweepUser(UserAiSettings s) {
        List<AiConnection> all = store.usable(s.userId());
        if (all.stream().noneMatch(AiConnection::enabled)) return;
        // no service available: only items rated by rule (8-K Items 3.01/3.02) are done now
        boolean aiAvailable = all.stream().anyMatch(this::available);
        int n = PER_SWEEP; // limits are checked per service and its owner (available)
        Instant since = Instant.now().minus(window);
        boolean shared = true;
        // shared: other users' sweeps run at the same time on the same newest items; fetch more and skip theirs
        int fetch = shared ? n * 4 : n;
        List<NewsItem> todo;
        if (UserAiSettings.MY_SYMBOLS.equals(s.scope())) {
            Set<String> symbols = new LinkedHashSet<>();
            watchlist.findByUserIdOrderByCreatedAtDesc(s.userId()).stream().map(WatchlistItem::symbol).forEach(symbols::add);
            scanner.get().latest().stream().limit(20).map(ScanCandidate::symbol).forEach(symbols::add);
            if (symbols.isEmpty()) return;
            // symbols are validated tickers ([A-Z.]), so a space-separated list is unambiguous
            todo = news.findUnratedFor(s.userId(), shared, since, String.join(" ", symbols), fetch);
        } else {
            // all tagged news: only stocks within the scanner's price range (+-10 %); the others are recorded as
            // skipped, so fetch more to fill the sweep
            // skipped, so fetch more to fill the sweep. While no AI service is available nothing gets rated and the
            // newest items would come back every time: look further back, so rule ratings and price skips go on.
            todo = priceFilter.keep(s.userId(), news.findUnrated(s.userId(), shared, since, aiAvailable ? fetch * 3 : 200));
        }
        int done = 0;
        for (NewsItem item : todo) {
            if (done >= n) break;
            // shared: rate each item once for everyone; skip what another user's AI is rating or has just rated
            if (shared && !inFlight.add(item.id())) continue;
            try {
                if (shared && ratings.existsByNewsIdAndUserIdIsNull(item.id())) continue;
                Optional<FilingRules.Fixed> rule = FilingRules.fixed(item);
                if (rule.isPresent()) {
                    // no AI call: not counted against the daily limit or a service's quota
                    rateByRule(s.userId(), item, rule.get(), shared);
                    continue;
                }
                if (!aiAvailable) continue;
                if (rateWithRotation(s, all, item, shared) == null) {
                    store.recordError(s.userId(), ALL_PAUSED);
                    return;
                }
                done++;
            } finally {
                if (shared) inFlight.remove(item.id());
            }
        }
        if (!aiAvailable) store.recordError(s.userId(), ALL_PAUSED);
        else if (s.lastError() != null && !todo.isEmpty()) store.recordError(s.userId(), null);
    }

    /** Stores a rule-based rating like an AI one (shared or the user's own), without rated_by: no quota is used. */
    private void rateByRule(Long userId, NewsItem item, FilingRules.Fixed f, boolean shared) {
        NewsRating saved = save(new NewsRating(null, item.id(), shared ? null : userId, (short) f.score(), f.catalyst(),
                f.summary(), null, FilingRules.PROVIDER, f.model(), null, null, null));
        RatingView view = RatingView.of(saved);
        if (saved.score() != null) events.publishEvent(NewsRated.of(item, saved));
        if (saved.userId() == null) hub.publish(SHARED_DEST, view);
        else hub.sendToUser(String.valueOf(userId), DEST, view);
    }

    /**
     * Tries the services in rotation order until one rates the item. A service that fails for reasons other than the
     * item itself is paused (rate limit 2 min, key/config 30 min, otherwise 5 min). Returns null if none was available.
     */
    private RatingView rateWithRotation(UserAiSettings s, List<AiConnection> all, NewsItem item, boolean shared) {
        item = withBody(item);
        AiException itemError = null;
        AiConnection itemErrorBy = null;
        for (AiConnection c : order(all)) {
            try {
                RatingView v = rate(s.userId(), c, item, shared);
                if (c.lastError() != null) store.recordError(c, null);
                return v;
            } catch (AiException e) {
                if (e.kind == AiException.Kind.QUOTA) {
                    // free credit / quota used up: left out until it resets (shown red in the profile)
                    usage.exhausted(c, e);
                    store.recordError(c, e.getMessage() + " (left out until the quota resets, next service takes over)");
                    continue;
                }
                if (e.itemSpecific()) {
                    // this service can't rate this item (refusal, unreadable answer): let the next one try
                    if (itemError == null) {
                        itemError = e;
                        itemErrorBy = c;
                    }
                    continue;
                }
                Duration pause = switch (e.kind) {
                    case OVERLOADED -> Duration.ofMinutes(1); // already retried twice
                    case RATE_LIMIT -> Duration.ofMinutes(2);
                    case AUTH, CONFIG -> Duration.ofMinutes(30);
                    default -> Duration.ofMinutes(5);
                };
                pausedUntil.put(c.id(), Instant.now().plus(pause));
                store.recordError(c, e.getMessage() + " (paused " + pause.toMinutes() + " min, next service takes over)");
                log.info("AI service {} of user {} paused {} min: {}", c.label(), c.userId(), pause.toMinutes(), e.getMessage());
            }
        }
        if (itemError == null) return null;
        // no service of this user could rate it: "not rateable" for this user only (others' AI may manage)
        RatingClient.Config cfg = store.config(itemErrorBy);
        NewsRating saved = save(new NewsRating(null, item.id(), s.userId(), null, null, null, itemError.getMessage(),
                cfg.provider().name(), client(cfg.provider()).modelName(cfg), itemErrorBy.id(), itemErrorBy.userId(), null));
        RatingView view = RatingView.of(saved);
        hub.sendToUser(String.valueOf(s.userId()), DEST, view);
        return view;
    }

    /** Models the key can use (see RatingClient.listModels); cached 10 min per provider + key. */
    public List<RatingClient.ModelOption> models(RatingClient.Config cfg) {
        String k = cfg.provider() + ":" + (cfg.apiKey() == null ? "" : sha256(cfg.apiKey()));
        CachedModels hit = modelCache.get(k);
        if (hit != null && hit.at().plus(Duration.ofMinutes(10)).isAfter(Instant.now())) return hit.models();
        List<RatingClient.ModelOption> list = client(cfg.provider()).listModels(cfg);
        if (modelCache.size() > 200) modelCache.clear();
        modelCache.put(k, new CachedModels(list, Instant.now()));
        return list;
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record CachedModels(List<RatingClient.ModelOption> models, Instant at) {}

    private final Map<String, CachedModels> modelCache = new ConcurrentHashMap<>();

    /**
     * Rates one item for the user now ("↻ my AI"), with the user's own services in the instance's rotation. The item
     * has no shared rating yet: the result is shared. Otherwise it is the user's own (replacing their older one), seen
     * only by them; the shared rating stays as it is for everyone else.
     */
    public RatingView rateNow(Long userId, Long newsId) {
        List<AiConnection> all = store.connections(userId);
        if (all.stream().noneMatch(AiConnection::enabled)) {
            throw new AiException(AiException.Kind.CONFIG, "No AI service configured (Profile → AI news rating)");
        }
        NewsItem item = news.findById(newsId).orElseThrow(() -> new NoSuchElementException("news item not found"));
        if (item.publishedAt().isBefore(Instant.now().minus(maxAge))) {
            throw new AiException(AiException.Kind.CONFIG, "News older than " + maxAge.toHours() + " hours is not rated");
        }
        boolean shared = !ratings.existsByNewsIdAndUserIdIsNull(newsId) && inFlight.add(newsId);
        try {
            ratings.deleteByUserIdAndNewsId(userId, newsId); // an explicit re-rate replaces the user's own older one
            RatingView v = rateWithRotation(store.get(userId), all, item, shared);
            if (v == null) throw new AiException(AiException.Kind.RATE_LIMIT, ALL_PAUSED);
            return v;
        } finally {
            if (shared) inFlight.remove(newsId);
        }
    }

    /** A test call of one service with a fixed sample release, not stored. Success lifts a pause. */
    public RatingView test(Long userId, Long connectionId) {
        AiConnection c = store.connection(userId, connectionId);
        NewsItem sample = new NewsItem(-1L, "Sample", "sample", "PRESS_RELEASE",
                "Acme Biotech Receives FDA Approval for Lead Drug Candidate ACM-101",
                "https://example.com/sample", "Acme Biotech, Inc. (NASDAQ: ACMB) today announced that the U.S. Food and Drug "
                + "Administration has approved ACM-101 for the treatment of moderate to severe plaque psoriasis.", null,
                ",ACMB,", Instant.now(), Instant.now());
        RatingClient.Config cfg = store.config(c);
        RatingClient client = client(cfg.provider());
        AiRating r;
        AiHttp.clearCaptured();
        try {
            r = RatingPrompt.parse(json, client.answer(cfg, sample));
        } catch (AiException e) {
            if (e.kind == AiException.Kind.QUOTA) usage.exhausted(c, e);
            store.recordError(c, e.getMessage());
            throw e;
        } finally {
            usage.noteHeaders(c, AiHttp.captured());
        }
        pausedUntil.remove(c.id());
        usage.available(c.id());
        store.recordError(c, null);
        return new RatingView(null, r.score(), RatingView.label(r.score()), r.catalyst(), r.summary(), null,
                cfg.provider().name(), client.modelName(cfg), Instant.now(), false);
    }

    private RatingClient client(AiProvider p) {
        return clients.stream().filter(c -> c.supports(p)).findFirst()
                .orElseThrow(() -> new AiException(AiException.Kind.CONFIG, "no client for " + p));
    }

    /** Rates with one service and stores the result. Every failure is thrown (the caller decides). */
    private RatingView rate(Long userId, AiConnection c, NewsItem item, boolean shared) {
        RatingClient.Config cfg = store.config(c);
        RatingClient client = client(cfg.provider());
        String answer = null;
        for (int attempt = 0; answer == null; attempt++) {
            AiHttp.clearCaptured();
            try {
                answer = client.answer(cfg, item);
            } catch (AiException e) {
                // busy for the moment (503 / 529): the same request usually works seconds later
                if (e.kind != AiException.Kind.OVERLOADED || attempt >= OVERLOAD_RETRIES.length) throw e;
                sleep(OVERLOAD_RETRIES[attempt]);
            } finally {
                usage.noteHeaders(c, AiHttp.captured());
            }
        }
        AiRating r = RatingPrompt.parse(json, answer);
        NewsRating saved = save(new NewsRating(null, item.id(), shared ? null : userId, (short) r.score(), r.catalyst(),
                r.summary(), null, cfg.provider().name(), client.modelName(cfg), c.id(), c.userId(), null));
        RatingView view = RatingView.of(saved);
        if (saved.score() != null) events.publishEvent(NewsRated.of(item, saved));
        if (saved.userId() == null) hub.publish(SHARED_DEST, view);
        else hub.sendToUser(String.valueOf(userId), DEST, view);
        return view;
    }

    private NewsRating save(NewsRating r) {
        try {
            return ratings.save(r);
        } catch (Exception e) {
            // rated concurrently (one shared rating per item, one own per user): return what is stored
            Optional<NewsRating> stored = r.userId() == null ? ratings.findByNewsIdAndUserIdIsNull(r.newsId())
                    : ratings.findByUserIdAndNewsIdIn(r.userId(), List.of(r.newsId())).stream().findFirst();
            return stored.orElse(r);
        }
    }

    /**
     * Fetches the release text once for items whose feed had only a snippet ("" marks a failed attempt).
     * Halts and SEC filing indexes are skipped: their text is in the summary already.
     */
    private NewsItem withBody(NewsItem n) {
        if (n.body() != null || n.id() == null || "HALT".equals(n.kind()) || "FILING".equals(n.kind())) return n;
        String body = "";
        try {
            String text = Articles.text(http.page(n.url()));
            if (text != null && text.length() > 80) body = text;
        } catch (Exception ignored) {
            // keep snippet only
        }
        NewsItem updated = new NewsItem(n.id(), n.source(), n.sourceId(), n.kind(), n.title(), n.url(), n.summary(), body,
                n.symbols(), n.publishedAt(), n.createdAt());
        try {
            news.update(updated);
        } catch (Exception ignored) {
            // item purged meanwhile
        }
        return updated;
    }
}
