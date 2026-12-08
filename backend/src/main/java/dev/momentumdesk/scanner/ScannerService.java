package dev.momentumdesk.scanner;

import dev.momentumdesk.config.AppConfig;
import dev.momentumdesk.market.*;
import dev.momentumdesk.market.MarketModels.*;
import dev.momentumdesk.news.NewsItem;
import dev.momentumdesk.news.NewsService;
import dev.momentumdesk.realtime.Hub;
import io.micronaut.scheduling.annotation.Scheduled;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Builds the market-wide candidate list every cycle:
 * Alpaca top gainers + most actives → snapshots → avg daily volume, float, news, 5-minute momentum.
 * Users then filter this list with their own criteria (see ScannerFilter).
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class ScannerService {
    private static final Logger log = LoggerFactory.getLogger(ScannerService.class);
    private static final Pattern COMMON_STOCK = Pattern.compile("[A-Z]{1,5}");

    private final AlpacaDataClient data;
    private final FundamentalsService fundamentals;
    private final NewsService news;
    private final MarketStreamService stream;
    private final Hub hub;
    private final int candidateLimit;

    private record AvgVol(LocalDate day, Long avg) {}

    private record Base(String sym, double price, double prevClose, double open, double high, double low, long volume) {}

    private final Map<String, AvgVol> avgVolume = new ConcurrentHashMap<>();
    private volatile List<ScanCandidate> latest = List.of();
    private volatile Instant updatedAt;
    private volatile String lastError;

    public ScannerService(AlpacaDataClient data, FundamentalsService fundamentals, NewsService news,
                          MarketStreamService stream, Hub hub, AppConfig config) {
        this.data = data;
        this.fundamentals = fundamentals;
        this.news = news;
        this.stream = stream;
        this.hub = hub;
        this.candidateLimit = config.scannerCandidateLimit();
    }

    public List<ScanCandidate> latest() {
        return latest;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public String lastError() {
        return lastError;
    }

    @Scheduled(initialDelay = "5s", fixedDelay = "${app.scanner.interval:15s}")
    void scan() {
        if (!data.configured()) {
            lastError = "Market data disabled: set ALPACA_DATA_KEY and ALPACA_DATA_SECRET";
            return;
        }
        try {
            latest = buildCandidates();
            updatedAt = Instant.now();
            lastError = null;
            hub.publish("/topic/scanner", Map.of("updatedAt", updatedAt.toString(), "count", latest.size()));
            stream.setScannerSymbols(latest.stream().limit(30).map(ScanCandidate::symbol).toList());
        } catch (Exception e) {
            lastError = e.getMessage();
            log.warn("Scan failed: {}", e.getMessage());
        }
    }

    private List<ScanCandidate> buildCandidates() {
        Map<String, Long> activeVolume = new HashMap<>();
        Set<String> symbols = new LinkedHashSet<>();
        for (Mover m : data.topGainers(50)) symbols.add(m.symbol());
        for (Active a : data.mostActives(100)) {
            symbols.add(a.symbol());
            activeVolume.put(a.symbol(), a.volume());
        }
        symbols.removeIf(s -> s == null || !COMMON_STOCK.matcher(s).matches());

        Map<String, Snapshot> snaps = data.snapshots(symbols);
        LocalDate today = MarketClock.today();

        List<Base> bases = new ArrayList<>();
        for (Snapshot s : snaps.values()) {
            Bar day = s.dailyBar();
            boolean dayIsToday = day != null && day.t() != null && MarketClock.dateOf(day.t()).equals(today);
            // before the open the snapshot's daily bar is still yesterday's, so its close is the previous close
            double prevClose = dayIsToday ? (s.prevDailyBar() == null ? Double.NaN : s.prevDailyBar().c())
                    : (day == null ? Double.NaN : day.c());
            double price = valid(s.lastPrice()) ? s.lastPrice() : s.minuteBar() != null ? s.minuteBar().c() : Double.NaN;
            if (!valid(price) || !valid(prevClose)) continue;
            long vol = Math.max(dayIsToday ? day.v() : 0, activeVolume.getOrDefault(s.symbol(), 0L));
            double open = dayIsToday ? day.o() : price;
            double high = dayIsToday ? Math.max(day.h(), price) : price;
            double low = dayIsToday ? Math.min(day.l(), price) : price;
            bases.add(new Base(s.symbol(), price, prevClose, open, high, low, vol));
        }
        bases.sort(Comparator.comparingDouble((Base b) -> b.price / b.prevClose).reversed());
        List<Base> top = bases.stream().limit(Math.max(10, candidateLimit)).toList();
        List<String> topSyms = top.stream().map(Base::sym).toList();

        fundamentals.request(topSyms);
        loadAverageVolumes(topSyms, today);
        Map<String, Double> change5m = fiveMinuteChange(topSyms.stream().limit(60).toList());

        Instant now = Instant.now();
        List<ScanCandidate> out = new ArrayList<>();
        for (Base b : top) {
            double changePct = pct(b.price, b.prevClose);
            AvgVol av = avgVolume.get(b.sym);
            Long avg = av == null ? null : av.avg();
            Double relVol = avg == null || avg == 0 ? null : round2((double) b.volume / avg);
            Optional<SymbolFundamentals> f = fundamentals.get(b.sym);
            Long flt = f.map(SymbolFundamentals::effectiveFloat).orElse(null);
            Optional<NewsItem> n = news.latestFor(b.sym);
            Double c5 = change5m.get(b.sym);
            out.add(new ScanCandidate(b.sym, f.map(SymbolFundamentals::companyName).orElse(null), b.price, b.prevClose,
                    round2(changePct), round2(pct(b.open, b.prevClose)), c5, b.volume, avg, relVol, flt,
                    f.map(SymbolFundamentals::source).orElse(null), b.high, b.low, b.price >= b.high * 0.98,
                    n.map(NewsItem::id).orElse(null), n.map(NewsItem::title).orElse(null), n.map(NewsItem::url).orElse(null),
                    n.map(NewsItem::source).orElse(null), n.map(NewsItem::publishedAt).orElse(null),
                    ScanCandidate.computeScore(changePct, relVol, flt, n.isPresent(), c5), now));
        }
        out.sort(Comparator.comparingDouble(ScanCandidate::score).reversed());
        return List.copyOf(out);
    }

    /** 30-session average daily volume, fetched once per symbol per day. */
    private void loadAverageVolumes(List<String> symbols, LocalDate today) {
        List<String> missing = symbols.stream()
                .filter(s -> avgVolume.get(s) == null || !avgVolume.get(s).day().equals(today)).toList();
        if (missing.isEmpty()) return;
        try {
            Map<String, List<Bar>> bars = data.bars(missing, "1Day", MarketClock.startOfDay(today.minusDays(45)),
                    MarketClock.startOfDay(today), data.historyFeed());
            for (String s : missing) {
                List<Bar> list = bars.getOrDefault(s, List.of());
                List<Bar> last = list.subList(Math.max(0, list.size() - 30), list.size());
                Long avg = last.isEmpty() ? null : Math.round(last.stream().mapToLong(Bar::v).average().orElse(0));
                avgVolume.put(s, new AvgVol(today, avg));
            }
        } catch (Exception e) {
            log.debug("Average volume lookup failed: {}", e.getMessage());
        }
    }

    private Map<String, Double> fiveMinuteChange(List<String> symbols) {
        Map<String, Double> out = new HashMap<>();
        if (symbols.isEmpty() || MarketClock.session(Instant.now()) == MarketClock.Session.CLOSED) return out;
        try {
            String feed = data.barFeed();
            Map<String, List<Bar>> bars = data.bars(symbols, "1Min", Instant.now().minus(Duration.ofMinutes(20)),
                    data.endFor(feed), feed);
            bars.forEach((sym, list) -> {
                if (list.size() < 2) return;
                Bar last = list.getLast();
                Instant cutoff = last.t().minus(Duration.ofMinutes(5));
                Bar base = list.stream().filter(b -> !b.t().isAfter(cutoff)).reduce((a, b) -> b).orElse(list.getFirst());
                out.put(sym, round2(pct(stream.lastPrice(sym).orElse(last.c()), base.o())));
            });
        } catch (Exception e) {
            log.debug("5m change lookup failed: {}", e.getMessage());
        }
        return out;
    }

    private static boolean valid(double d) {
        return !Double.isNaN(d) && d > 0;
    }

    private static double pct(double now, double base) {
        return base > 0 ? (now / base - 1) * 100 : 0;
    }

    private static double round2(double d) {
        return Math.round(d * 100) / 100.0;
    }
}
