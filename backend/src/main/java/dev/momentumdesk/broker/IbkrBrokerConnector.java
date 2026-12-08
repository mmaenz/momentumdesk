package dev.momentumdesk.broker;

import dev.momentumdesk.broker.BrokerModels.*;
import dev.momentumdesk.common.Http;
import dev.momentumdesk.common.Json;
import dev.momentumdesk.common.JsonHttp;
import dev.momentumdesk.market.ChartRange;
import dev.momentumdesk.market.MarketData;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;
import io.micronaut.json.tree.JsonNode;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Interactive Brokers via the Client Portal Web API gateway. The gateway holds the brokerage
 * session, so a user must log in once through the gateway's web page (and again when it expires).
 * Brackets are sent as a parent order plus child orders linked via cOID/parentId.
 * Chart bars and quotes come from the gateway's market data endpoints (needs the account's market data permissions).
 */
public class IbkrBrokerConnector implements BrokerConnector, MarketData {
    private static final String NAME = "IBKR";
    private static final Map<String, Long> CONID_CACHE = new ConcurrentHashMap<>();

    private final JsonHttp http;
    private final HttpClient client;
    private final String base;
    private final String accountId;
    private final int maxConfirmations;

    public IbkrBrokerConnector(JsonHttp http, HttpClient client, String gatewayUrl, String accountId, int maxConfirmations) {
        if (accountId == null || accountId.isBlank()) throw new BrokerException("IBKR account id is not configured");
        this.http = http;
        this.client = client;
        this.base = gatewayUrl.endsWith("/") ? gatewayUrl.substring(0, gatewayUrl.length() - 1) : gatewayUrl;
        this.accountId = accountId.trim();
        this.maxConfirmations = maxConfirmations;
    }

    static final String NOT_LOGGED_IN = "IBKR: not logged in. Click \"Log in to IBKR\" next to the broker switch on the "
            + "dashboard (IBKR ends sessions daily, and each stop of your gateway ends it too).";

    private JsonNode call(String method, String path, Object body) {
        try {
            return BrokerException.wrap(NAME, () -> http.send(client, method, base + path,
                    Map.of("User-Agent", "MomentumDesk"), body));
        } catch (BrokerException e) {
            // the gateway answers 401 to everything until the user has logged in to IBKR on its page
            if (isUnauthorized(e)) throw new BrokerException(NOT_LOGGED_IN, e);
            throw e;
        }
    }

    static boolean isUnauthorized(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof dev.momentumdesk.common.HttpCallException h && h.status() == 401) return true;
        }
        return false;
    }

    private String acct() {
        return Http.enc(accountId);
    }

    @Override
    public AccountInfo account() {
        JsonNode accounts = call("GET", "/portfolio/accounts", null); // must be called before other portfolio endpoints
        JsonNode s = call("GET", "/portfolio/" + acct() + "/summary", null);
        return new AccountInfo(accountId, baseCurrency(accountId, s, accounts), amount(s, "netliquidation"),
                amount(s, "totalcashvalue"), amount(s, "buyingpower"), "ACTIVE");
    }

    /**
     * The account's base currency as IBKR reports it, in which the summary amounts are (e.g. EUR for a European
     * account): the summary's own currency, else the account list's. Never guessed: without one the request fails.
     */
    static String baseCurrency(String accountId, JsonNode summary, JsonNode accounts) {
        String c = Json.text(Json.at(summary, "netliquidation"), "currency");
        if (c == null || c.isBlank()) {
            for (JsonNode a : Json.items(accounts)) {
                if (accountId.equals(Json.text(a, "id")) || accountId.equals(Json.text(a, "accountId"))) {
                    c = Json.text(a, "currency");
                }
            }
        }
        if (c == null || c.isBlank()) throw new BrokerException("IBKR did not report the currency of account " + accountId);
        return c.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private static BigDecimal amount(JsonNode summary, String key) {
        return Json.dec(Json.at(summary, key), "amount");
    }

    @Override
    public List<Position> positions() {
        call("GET", "/portfolio/accounts", null);
        List<Position> out = new ArrayList<>();
        for (JsonNode p : Json.items(call("GET", "/portfolio/" + acct() + "/positions/0", null))) {
            if (Json.dbl(p, "position") == 0) continue;
            String sym = Optional.ofNullable(Json.text(p, "ticker")).orElse(Json.text(p, "contractDesc"));
            out.add(new Position(sym, Json.dec(p, "position"), Json.dec(p, "avgCost"), Json.dec(p, "mktPrice"),
                    Json.dec(p, "mktValue"), Json.dec(p, "unrealizedPnl")));
        }
        return out;
    }

    @Override
    public List<BrokerOrder> openOrders() {
        call("GET", "/iserver/accounts", null);
        List<BrokerOrder> out = new ArrayList<>();
        for (JsonNode o : Json.items(call("GET", "/iserver/account/orders", null), "orders")) {
            String status = Json.text(o, "status");
            if (status != null && (status.equalsIgnoreCase("Filled") || status.equalsIgnoreCase("Cancelled"))) continue;
            long ts = Json.lng(o, "lastExecutionTime_r");
            out.add(new BrokerOrder(Json.text(o, "orderId"), Json.text(o, "parentId"), Json.text(o, "ticker"),
                    Json.text(o, "side"), Json.dec(o, "totalSize"), Json.text(o, "orderType"),
                    Json.dec(o, "price"), Json.dec(o, "auxPrice"), status, ts > 0 ? Instant.ofEpochMilli(ts) : null));
        }
        return out;
    }

    long conid(String symbol) {
        return CONID_CACHE.computeIfAbsent(symbol.toUpperCase(), s -> {
            JsonNode n = call("GET", "/trsrv/stocks?symbols=" + Http.enc(s), null);
            for (JsonNode inst : Json.items(n, s)) {
                for (JsonNode c : Json.items(inst, "contracts")) {
                    if (Json.bool(c, "isUS")) return Json.lng(c, "conid");
                }
            }
            throw new BrokerException("IBKR: no US stock contract found for " + s);
        });
    }

    @Override
    public OrderResult place(OrderRequest r) {
        call("GET", "/iserver/accounts", null);
        return submit(buildOrders(r, conid(r.symbol()), accountId));
    }

    static List<Map<String, Object>> buildOrders(OrderRequest r, long conid, String accountId) {
        String parentRef = "md-" + UUID.randomUUID();
        List<Map<String, Object>> orders = new ArrayList<>();

        Map<String, Object> parent = new LinkedHashMap<>();
        parent.put("acctId", accountId);
        parent.put("conid", conid);
        parent.put("cOID", parentRef);
        parent.put("orderType", r.type() == OrderType.LIMIT ? "LMT" : "MKT");
        if (r.type() == OrderType.LIMIT) parent.put("price", r.limitPrice());
        parent.put("side", r.side().name());
        parent.put("tif", r.tif().name());
        parent.put("quantity", r.qty());
        parent.put("outsideRTH", r.extendedHours());
        orders.add(parent);

        String exitSide = r.side().opposite().name();
        if (r.stopLoss() != null) orders.add(child(accountId, conid, parentRef, "STP", r.stopLoss(), exitSide, r));
        if (r.takeProfit() != null) orders.add(child(accountId, conid, parentRef, "LMT", r.takeProfit(), exitSide, r));
        return orders;
    }

    private static Map<String, Object> child(String acct, long conid, String parentRef, String type, BigDecimal price,
                                             String side, OrderRequest r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("acctId", acct);
        o.put("conid", conid);
        o.put("orderType", type);
        o.put("price", price);
        o.put("side", side);
        o.put("tif", "GTC");
        o.put("quantity", r.qty());
        o.put("parentId", parentRef);
        o.put("outsideRTH", r.extendedHours());
        return o;
    }

    /** Posts orders and answers the gateway's "are you sure?" precaution prompts. */
    private OrderResult submit(List<Map<String, Object>> orders) {
        JsonNode resp = call("POST", "/iserver/account/" + acct() + "/orders", Map.of("orders", orders));
        List<String> confirmed = new ArrayList<>();
        for (int i = 0; i <= maxConfirmations; i++) {
            List<JsonNode> list = Json.items(resp);
            if (list.isEmpty()) {
                if (Json.text(resp, "error") != null) throw new BrokerException("IBKR: " + Json.text(resp, "error"));
                throw new BrokerException("IBKR: empty order response");
            }
            JsonNode first = list.getFirst();
            if (Json.text(first, "order_id") != null) {
                String msg = confirmed.isEmpty() ? "Order accepted by IBKR" : "Accepted after confirming: " + String.join(" | ", confirmed);
                return new OrderResult(Json.text(first, "order_id"), Json.text(first, "order_status"), msg);
            }
            if (Json.text(first, "error") != null) throw new BrokerException("IBKR: " + Json.text(first, "error"));
            String replyId = Json.text(first, "id");
            if (replyId == null) throw new BrokerException("IBKR: unexpected order response");
            Json.items(first, "message").forEach(m -> confirmed.add(m.coerceStringValue()));
            resp = call("POST", "/iserver/reply/" + Http.enc(replyId), Map.of("confirmed", true));
        }
        throw new BrokerException("IBKR: too many confirmation prompts: " + String.join(" | ", confirmed));
    }

    @Override
    public void cancel(String orderId) {
        call("DELETE", "/iserver/account/" + acct() + "/order/" + Http.enc(orderId), null);
    }

    @Override
    public OrderResult closePosition(String symbol) {
        Position p = positions().stream().filter(x -> symbol.equalsIgnoreCase(x.symbol())).findFirst()
                .orElseThrow(() -> new BrokerException("IBKR: no open position in " + symbol));
        long qty = p.qty().abs().longValue();
        Side side = p.qty().signum() > 0 ? Side.SELL : Side.BUY;
        return place(new OrderRequest(symbol, side, qty, OrderType.MARKET, null, null, null, TimeInForce.DAY, false));
    }

    /** Chart timeframe → gateway period and bar size (the gateway returns at most 1000 bars per request). */
    private static final Map<String, String[]> HISTORY = Map.of(
            "1Min", new String[]{"1d", "1min"}, "5Min", new String[]{"5d", "5min"},
            "15Min", new String[]{"10d", "15min"}, "1Hour", new String[]{"30d", "1h"},
            "1Day", new String[]{"1y", "1d"});

    /** Snapshot field ids: last, bid, ask, open, high, low, volume (raw), volume (formatted), prior close. */
    private static final String SNAPSHOT_FIELDS = "31,84,86,7295,70,71,7762,87,7741";

    @Override
    public List<Bar> bars(String symbol, String timeframe) {
        ChartRange.lookback(timeframe); // validates
        String[] h = HISTORY.get(timeframe);
        call("GET", "/iserver/accounts", null); // market data needs the brokerage session
        boolean intraday = !timeframe.equals("1Day");
        JsonNode n = call("GET", "/iserver/marketdata/history?conid=" + conid(symbol) + "&period=" + h[0]
                + "&bar=" + h[1] + "&outsideRth=" + intraday, null);
        return parseHistory(n, timeframe);
    }

    static List<Bar> parseHistory(JsonNode n, String timeframe) {
        double vf = Json.dbl(n, "volumeFactor");
        double volumeFactor = Double.isNaN(vf) || vf <= 0 ? 1 : vf;
        List<Bar> out = new ArrayList<>();
        for (JsonNode b : Json.items(n, "data")) {
            long t = Json.lng(b, "t");
            double o = Json.dbl(b, "o"), hi = Json.dbl(b, "h"), lo = Json.dbl(b, "l"), c = Json.dbl(b, "c");
            if (t <= 0 || Double.isNaN(o) || Double.isNaN(c)) continue;
            double v = Json.dbl(b, "v");
            out.add(new Bar(Instant.ofEpochMilli(t), o, hi, lo, c, Double.isNaN(v) ? 0 : Math.round(v * volumeFactor),
                    (hi + lo + c) / 3));
        }
        out.sort(Comparator.comparing(Bar::t));
        return timeframe.equals("1Min") ? ChartRange.latestSession(out) : out;
    }

    @Override
    public Optional<Snapshot> snapshot(String symbol) {
        call("GET", "/iserver/accounts", null);
        long conid = conid(symbol);
        String path = "/iserver/marketdata/snapshot?conids=" + conid + "&fields=" + SNAPSHOT_FIELDS;
        JsonNode s = Json.items(call("GET", path, null)).stream().findFirst().orElse(null);
        // the first request for a contract only starts the subscription; the data arrives with the next one
        if (s == null || Json.at(s, "31") == null) {
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            s = Json.items(call("GET", path, null)).stream().findFirst().orElse(null);
        }
        return Optional.ofNullable(s).map(x -> parseSnapshot(symbol.toUpperCase(), x, Instant.now()));
    }

    static Snapshot parseSnapshot(String symbol, JsonNode s, Instant now) {
        double last = num(Json.text(s, "31"));
        double open = num(Json.text(s, "7295")), high = num(Json.text(s, "70")), low = num(Json.text(s, "71"));
        double prior = num(Json.text(s, "7741"));
        long volume = (long) num(Json.text(s, "7762"));
        if (volume == 0) volume = (long) num(Json.text(s, "87"));
        Bar day = last > 0 ? new Bar(now, open > 0 ? open : last, Math.max(high, last), low > 0 ? low : last, last, volume, last) : null;
        Bar prev = prior > 0 ? new Bar(now.minus(java.time.Duration.ofDays(1)), prior, prior, prior, prior, 0, prior) : null;
        return new Snapshot(symbol, last, now, num(Json.text(s, "84")), num(Json.text(s, "86")), day, prev, null);
    }

    /**
     * Gateway values are strings, sometimes with a prefix ("C" = prior close, "H" = halted) or a K/M/B suffix
     * ("1.2M" volume). Missing or unparseable values give 0.
     */
    static double num(String raw) {
        if (raw == null) return 0;
        String v = raw.trim().replace(",", "").replaceFirst("^[A-Za-z]+", "");
        if (v.isEmpty()) return 0;
        double mult = 1;
        char last = Character.toUpperCase(v.charAt(v.length() - 1));
        if (last == 'K' || last == 'M' || last == 'B') {
            mult = last == 'K' ? 1e3 : last == 'M' ? 1e6 : 1e9;
            v = v.substring(0, v.length() - 1);
        }
        try {
            return Double.parseDouble(v) * mult;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * True once the user has logged in to IBKR on the gateway's page (brokerage session established); false while not
     * logged in (the gateway then answers 401). Throws if the gateway does not answer yet (still starting).
     */
    public boolean authenticated() {
        try {
            return Json.bool(call("POST", "/iserver/auth/status", null), "authenticated");
        } catch (BrokerException e) {
            if (isUnauthorized(e)) return false;
            throw e;
        }
    }

    /** Keeps the gateway session alive. */
    public void tickle() {
        call("POST", "/tickle", null);
    }
}
