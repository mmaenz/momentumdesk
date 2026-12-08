package dev.momentumdesk.market;

import dev.momentumdesk.common.Http;
import dev.momentumdesk.common.Json;
import dev.momentumdesk.common.JsonHttp;
import dev.momentumdesk.config.AppConfig;
import dev.momentumdesk.market.MarketModels.*;
import dev.momentumdesk.system.ApiKey;
import dev.momentumdesk.system.ApiKeyService;
import io.micronaut.json.tree.JsonNode;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Alpaca Market Data API (works with a free account). */
@Singleton
public class AlpacaDataClient {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AlpacaDataClient.class);
    /** free plans may query SIP data up to 15 minutes ago; one more minute of margin */
    static final Duration SIP_DELAY = Duration.ofMinutes(16);
    private static final Map<String, Duration> BAR_LENGTH = Map.of("1Min", Duration.ofMinutes(1),
            "5Min", Duration.ofMinutes(5), "15Min", Duration.ofMinutes(15), "1Hour", Duration.ofHours(1));
    private final JsonHttp http;
    private final AppConfig.Market cfg;
    private final ApiKeyService keys;

    public AlpacaDataClient(JsonHttp http, AppConfig config, ApiKeyService keys) {
        this.http = http;
        this.cfg = config.market();
        this.keys = keys;
    }

    public boolean configured() {
        return keys.alpacaConfigured();
    }

    private Map<String, String> headers() {
        return configured()
                ? Map.of("APCA-API-KEY-ID", keys.get(ApiKey.ALPACA_DATA_KEY), "APCA-API-SECRET-KEY", keys.get(ApiKey.ALPACA_DATA_SECRET))
                : Map.of();
    }

    public String historyFeed() {
        return cfg.historyFeed();
    }

    /** Bars endpoints know iex/sip only; "delayed_sip" means SIP bars that end 15 minutes ago. */
    public String barFeed() {
        return "delayed_sip".equals(cfg.snapshotFeed()) ? "sip" : cfg.snapshotFeed();
    }

    /** Free plans may not query the most recent 15 minutes of SIP data. */
    public Instant endFor(String feed) {
        return "sip".equals(feed) && !"sip".equals(cfg.snapshotFeed()) ? Instant.now().minusSeconds(16 * 60) : null;
    }

    private JsonNode get(String path, Map<String, ?> query) {
        return get(path, query, headers());
    }

    private JsonNode get(String path, Map<String, ?> query, Map<String, String> headers) {
        return http.get(cfg.dataUrl() + path + "?" + Http.query(query), headers);
    }

    /** Market data with a broker account's own Alpaca keys (paper and live keys both work on the data API). */
    public MarketData withKeys(String key, String secret) {
        Map<String, String> h = Map.of("APCA-API-KEY-ID", key, "APCA-API-SECRET-KEY", secret);
        return new MarketData() {
            @Override
            public List<Bar> bars(String symbol, String timeframe) {
                return ChartRange.bars(timeframe, (start, tf) -> {
                    if (tf.equals("1Day")) {
                        return fetchBars(List.of(symbol), tf, start, endFor(historyFeed()), historyFeed(), h).getOrDefault(symbol, List.of());
                    }
                    return chartBars(symbol, tf, start, Instant.now(), h);
                });
            }

            @Override
            public Optional<Snapshot> snapshot(String symbol) {
                return Optional.ofNullable(fetchSnapshots(List.of(symbol), h).get(symbol));
            }
        };
    }

    /**
     * Where intraday chart bars switch from SIP to IEX on the free plan: the start of the bar that contains
     * "now - 16 minutes". Bars before it are complete SIP bars; from it on, IEX. Alpaca aligns bars to UTC multiples
     * of their length.
     */
    static Instant sipBoundary(Instant now, Duration length) {
        long cutoff = now.minus(SIP_DELAY).toEpochMilli();
        return Instant.ofEpochMilli(cutoff - Math.floorMod(cutoff, length.toMillis()));
    }

    /** SIP bars before the boundary, IEX bars from it on (each list sorted by time). */
    static List<Bar> merge(List<Bar> sip, List<Bar> iex, Instant boundary) {
        List<Bar> out = new ArrayList<>(sip.size() + iex.size());
        for (Bar b : sip) if (b.t().isBefore(boundary)) out.add(b);
        for (Bar b : iex) if (!b.t().isBefore(boundary)) out.add(b);
        return out;
    }

    /**
     * Intraday chart bars. On the free IEX feed (one exchange, ~2-3 % of the volume: thin stocks show single trades
     * as flat dashes), everything older than 16 minutes comes from SIP, the consolidated tape of all exchanges, which
     * free plans may query with that delay; only the newest bars are IEX. With a SIP plan everything is SIP. If SIP
     * is refused, all bars come from IEX as before.
     */
    private List<Bar> chartBars(String symbol, String tf, Instant start, Instant now, Map<String, String> h) {
        String live = barFeed();
        Duration length = BAR_LENGTH.get(tf);
        if (!"iex".equals(live) || length == null) {
            return fetchBars(List.of(symbol), tf, start, endFor(live), live, h).getOrDefault(symbol, List.of());
        }
        Instant boundary = sipBoundary(now, length);
        List<Bar> sip = List.of();
        if (start.isBefore(boundary)) {
            try {
                sip = fetchBars(List.of(symbol), tf, start, boundary, "sip", h).getOrDefault(symbol, List.of());
            } catch (RuntimeException e) {
                log.debug("SIP bars of {} unavailable, using IEX: {}", symbol, e.getMessage());
                return fetchBars(List.of(symbol), tf, start, null, "iex", h).getOrDefault(symbol, List.of());
            }
        }
        Instant iexStart = start.isAfter(boundary) ? start : boundary;
        List<Bar> iex = fetchBars(List.of(symbol), tf, iexStart, null, "iex", h).getOrDefault(symbol, List.of());
        return merge(sip, iex, boundary);
    }

    public List<Mover> topGainers(int top) {
        JsonNode n = get("/v1beta1/screener/stocks/movers", Map.of("top", Math.min(top, 50)));
        List<Mover> out = new ArrayList<>();
        for (JsonNode g : Json.items(n, "gainers")) {
            out.add(new Mover(Json.text(g, "symbol"), Json.dbl(g, "price"), Json.dbl(g, "percent_change")));
        }
        return out;
    }

    public List<Active> mostActives(int top) {
        JsonNode n = get("/v1beta1/screener/stocks/most-actives", Map.of("by", "volume", "top", Math.min(top, 100)));
        List<Active> out = new ArrayList<>();
        for (JsonNode a : Json.items(n, "most_actives")) {
            out.add(new Active(Json.text(a, "symbol"), Json.lng(a, "volume"), Json.lng(a, "trade_count")));
        }
        return out;
    }

    public Map<String, Snapshot> snapshots(Collection<String> symbols) {
        return fetchSnapshots(symbols, headers());
    }

    private Map<String, Snapshot> fetchSnapshots(Collection<String> symbols, Map<String, String> headers) {
        Map<String, Snapshot> out = new HashMap<>();
        List<String> all = new ArrayList<>(symbols);
        for (int i = 0; i < all.size(); i += 100) {
            String joined = String.join(",", all.subList(i, Math.min(all.size(), i + 100)));
            JsonNode n = get("/v2/stocks/snapshots", Map.of("symbols", joined, "feed", cfg.snapshotFeed()), headers);
            for (Map.Entry<String, JsonNode> e : Json.fields(n)) {
                JsonNode s = e.getValue();
                if (s == null || s.isNull()) continue;
                JsonNode trade = Json.at(s, "latestTrade");
                JsonNode quote = Json.at(s, "latestQuote");
                out.put(e.getKey(), new Snapshot(e.getKey(), Json.dbl(trade, "p"), Json.time(trade, "t"),
                        Json.dbl(quote, "bp"), Json.dbl(quote, "ap"),
                        bar(Json.at(s, "dailyBar")), bar(Json.at(s, "prevDailyBar")), bar(Json.at(s, "minuteBar"))));
            }
        }
        return out;
    }

    public Optional<Snapshot> snapshot(String symbol) {
        return Optional.ofNullable(snapshots(List.of(symbol)).get(symbol));
    }

    static Bar bar(JsonNode b) {
        if (b == null) return null;
        return new Bar(Json.time(b, "t"), Json.dbl(b, "o"), Json.dbl(b, "h"), Json.dbl(b, "l"), Json.dbl(b, "c"),
                Json.lng(b, "v"), Json.dbl(b, "vw"));
    }

    /** Multi-symbol bars with pagination. timeframe e.g. 1Min, 5Min, 1Day. */
    public Map<String, List<Bar>> bars(Collection<String> symbols, String timeframe, Instant start, Instant end, String feed) {
        return fetchBars(symbols, timeframe, start, end, feed, headers());
    }

    private Map<String, List<Bar>> fetchBars(Collection<String> symbols, String timeframe, Instant start, Instant end,
                                             String feed, Map<String, String> headers) {
        Map<String, List<Bar>> out = new HashMap<>();
        if (symbols.isEmpty()) return out;
        String token = null;
        int pages = 0;
        do {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("symbols", String.join(",", symbols));
            q.put("timeframe", timeframe);
            q.put("start", start.toString());
            q.put("end", end == null ? null : end.toString());
            q.put("limit", 10000);
            q.put("feed", feed);
            q.put("adjustment", "split");
            q.put("sort", "asc");
            q.put("page_token", token);
            JsonNode n = get("/v2/stocks/bars", q, headers);
            for (Map.Entry<String, JsonNode> e : Json.fields(Json.at(n, "bars"))) {
                List<Bar> list = out.computeIfAbsent(e.getKey(), k -> new ArrayList<>());
                for (JsonNode b : Json.items(e.getValue())) list.add(bar(b));
            }
            token = Json.text(n, "next_page_token");
        } while (token != null && ++pages < 20);
        return out;
    }

    public List<Bar> bars(String symbol, String timeframe, Instant start, Instant end, String feed) {
        return bars(List.of(symbol), timeframe, start, end, feed).getOrDefault(symbol, List.of());
    }

    public List<NewsArticle> news(Instant start, int limit) {
        JsonNode n = get("/v1beta1/news", Map.of("start", start.toString(), "limit", Math.min(limit, 50), "sort", "desc"));
        List<NewsArticle> out = new ArrayList<>();
        for (JsonNode a : Json.items(n, "news")) {
            List<String> syms = Json.items(a, "symbols").stream().map(JsonNode::coerceStringValue).toList();
            out.add(new NewsArticle(Json.text(a, "id"), Json.text(a, "headline"), Json.text(a, "summary"),
                    Json.text(a, "url"), Json.text(a, "source"), syms, Json.time(a, "created_at")));
        }
        return out;
    }
}
