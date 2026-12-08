package dev.momentumdesk.market;

import dev.momentumdesk.common.Http;
import dev.momentumdesk.common.Json;
import dev.momentumdesk.common.JsonHttp;
import dev.momentumdesk.config.AppConfig;
import dev.momentumdesk.system.ApiKey;
import dev.momentumdesk.system.ApiKeyService;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.annotation.PreDestroy;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Float / shares-outstanding lookup. Sources in order:
 * FMP (real free float, needs free key) → SEC XBRL dei:EntityCommonStockSharesOutstanding → Finnhub.
 * Lookups run on one background thread to respect the SEC's 10 req/s fair-use limit.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class FundamentalsService {
    private static final Logger log = LoggerFactory.getLogger(FundamentalsService.class);

    private final SymbolFundamentalsRepository repo;
    private final SecDirectory sec;
    private final JsonHttp http;
    private final AppConfig.Fundamentals cfg;
    private final ApiKeyService keys;
    private final Map<String, SymbolFundamentals> cache = new ConcurrentHashMap<>();
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fundamentals");
        t.setDaemon(true);
        return t;
    });

    public FundamentalsService(SymbolFundamentalsRepository repo, SecDirectory sec, JsonHttp http, AppConfig config,
                               ApiKeyService keys) {
        this.keys = keys;
        this.repo = repo;
        this.sec = sec;
        this.http = http;
        this.cfg = config.fundamentals();
    }

    @EventListener
    void warm(StartupEvent e) {
        repo.findAll().forEach(f -> cache.put(f.symbol(), f));
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    public Optional<SymbolFundamentals> get(String symbol) {
        return Optional.ofNullable(cache.get(symbol));
    }

    /** Queues background lookups for symbols that are missing or stale. Non-blocking. */
    public void request(Collection<String> symbols) {
        for (String s : symbols) {
            if (!isStale(cache.get(s)) || !pending.add(s)) continue;
            worker.submit(() -> {
                try {
                    load(s);
                } finally {
                    pending.remove(s);
                }
            });
        }
    }

    private boolean isStale(SymbolFundamentals f) {
        if (f == null) return true;
        var maxAge = f.source() == null ? AppConfig.days(1) : AppConfig.days(cfg.cacheDays());
        return f.updatedAt().isBefore(Instant.now().minus(maxAge));
    }

    private record Lookup(Long shares, Long floatShares, String source, String name) {}

    private void load(String symbol) {
        var company = sec.byTicker(symbol);
        Long cik = company.map(SecDirectory.Company::cik).orElse(null);
        String name = company.map(SecDirectory.Company::name).orElse(null);
        Lookup found = null;
        try {
            String fmp = keys.get(ApiKey.FMP_API_KEY);
            String finnhub = keys.get(ApiKey.FINNHUB_API_KEY);
            if (fmp != null) found = fromFmp(symbol, fmp);
            if (found == null && cik != null) found = fromSec(cik);
            if (found == null && finnhub != null) found = fromFinnhub(symbol, finnhub);
        } catch (Exception e) {
            log.debug("Fundamentals lookup failed for {}: {}", symbol, e.getMessage());
        }
        if (name == null && found != null) name = found.name();
        SymbolFundamentals f = new SymbolFundamentals(symbol, cik, name,
                found == null ? null : found.shares(), found == null ? null : found.floatShares(),
                found == null ? null : found.source(), Instant.now());
        try {
            cache.put(symbol, repo.existsById(symbol) ? repo.update(f) : repo.save(f));
        } catch (Exception e) {
            log.warn("Cannot store fundamentals for {}: {}", symbol, e.getMessage());
        }
    }

    private Lookup fromFmp(String symbol, String key) {
        JsonNode n = http.get("https://financialmodelingprep.com/stable/shares-float?"
                + Http.query(Map.of("symbol", symbol, "apikey", key)), Map.of());
        List<JsonNode> rows = Json.items(n);
        if (rows.isEmpty()) return null;
        long fl = Json.lng(rows.getFirst(), "floatShares");
        long out = Json.lng(rows.getFirst(), "outstandingShares");
        return fl > 0 ? new Lookup(out > 0 ? out : null, fl, "FMP", null) : null;
    }

    private Lookup fromSec(long cik) throws InterruptedException {
        Thread.sleep(150); // stay well below the SEC rate limit
        JsonNode n = sec.get("https://data.sec.gov/api/xbrl/companyconcept/CIK" + String.format("%010d", cik)
                + "/dei/EntityCommonStockSharesOutstanding.json");
        Long latest = latestShares(n);
        return latest != null && latest > 0 ? new Lookup(latest, null, "SEC", null) : null;
    }

    /** Picks the most recently filed value; sums share classes reported in the same filing for the same date. */
    static Long latestShares(JsonNode concept) {
        List<JsonNode> shares = Json.items(Json.at(Json.at(concept, "units"), "shares"));
        String bestFiled = null, bestEnd = null, bestAccn = null;
        for (JsonNode e : shares) {
            String filed = Objects.toString(Json.text(e, "filed"), ""), end = Objects.toString(Json.text(e, "end"), "");
            if (bestFiled == null || filed.compareTo(bestFiled) > 0 || (filed.equals(bestFiled) && end.compareTo(bestEnd) > 0)) {
                bestFiled = filed;
                bestEnd = end;
                bestAccn = Objects.toString(Json.text(e, "accn"), "");
            }
        }
        if (bestFiled == null) return null;
        Set<Long> seen = new HashSet<>();
        long total = 0;
        for (JsonNode e : shares) {
            if (bestAccn.equals(Json.text(e, "accn")) && bestEnd.equals(Json.text(e, "end"))) {
                long v = Json.lng(e, "val");
                if (seen.add(v)) total += v;
            }
        }
        return total;
    }

    private Lookup fromFinnhub(String symbol, String key) {
        JsonNode n = http.get("https://finnhub.io/api/v1/stock/profile2?"
                + Http.query(Map.of("symbol", symbol, "token", key)), Map.of());
        double millions = Json.dbl(n, "shareOutstanding");
        return millions > 0 ? new Lookup(Math.round(millions * 1_000_000), null, "FINNHUB", Json.text(n, "name")) : null;
    }
}
