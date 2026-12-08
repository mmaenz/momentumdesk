package dev.momentumdesk.broker;

import dev.momentumdesk.broker.BrokerModels.*;
import dev.momentumdesk.common.Http;
import dev.momentumdesk.common.Json;
import dev.momentumdesk.common.JsonHttp;
import io.micronaut.json.tree.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Alpaca Trading API v2. Paper and live use the same API on different hosts.
 * Bracket = entry + take-profit limit + stop-loss stop, OTO = entry + one exit.
 */
public class AlpacaBrokerConnector implements BrokerConnector {
    private static final String NAME = "Alpaca";
    private final JsonHttp http;
    private final String base;
    private final Map<String, String> headers;

    public AlpacaBrokerConnector(JsonHttp http, String baseUrl, String key, String secret) {
        this.http = http;
        this.base = baseUrl;
        this.headers = Map.of("APCA-API-KEY-ID", key, "APCA-API-SECRET-KEY", secret);
    }

    private JsonNode call(String method, String path, Object body) {
        return BrokerException.wrap(NAME, () -> http.send(Http.client(), method, base + path, headers, body));
    }

    /** /v2/account/activities/FILL, paged with page_token (= id of the last activity of the previous page). */
    @Override
    public List<Fill> fills() {
        List<Fill> out = new ArrayList<>();
        String token = null;
        for (int page = 0; page < 500; page++) {
            String path = "/v2/account/activities/FILL?direction=asc&page_size=100"
                    + (token == null ? "" : "&page_token=" + Http.enc(token));
            List<JsonNode> items = Json.items(call("GET", path, null));
            for (JsonNode a : items) {
                String side = Json.text(a, "side");
                out.add(new Fill(Json.text(a, "id"), Json.text(a, "symbol"),
                        "buy".equalsIgnoreCase(side) ? Side.BUY : Side.SELL,
                        Json.dec(a, "qty"), Json.dec(a, "price"), Json.time(a, "transaction_time")));
            }
            if (items.size() < 100) break;
            token = Json.text(items.getLast(), "id");
        }
        return out;
    }

    @Override
    public AccountInfo account() {
        JsonNode n = call("GET", "/v2/account", null);
        String currency = Json.text(n, "currency");
        // as Alpaca reports it, never assumed
        if (currency == null || currency.isBlank()) throw new BrokerException("Alpaca did not report the account currency");
        return new AccountInfo(Json.text(n, "account_number"), currency.trim().toUpperCase(java.util.Locale.ROOT), Json.dec(n, "equity"),
                Json.dec(n, "cash"), Json.dec(n, "buying_power"), Json.text(n, "status"));
    }

    @Override
    public List<Position> positions() {
        List<Position> out = new ArrayList<>();
        for (JsonNode p : Json.items(call("GET", "/v2/positions", null))) {
            out.add(new Position(Json.text(p, "symbol"), Json.dec(p, "qty"), Json.dec(p, "avg_entry_price"),
                    Json.dec(p, "current_price"), Json.dec(p, "market_value"), Json.dec(p, "unrealized_pl")));
        }
        return out;
    }

    @Override
    public List<BrokerOrder> openOrders() {
        List<BrokerOrder> out = new ArrayList<>();
        for (JsonNode o : Json.items(call("GET", "/v2/orders?status=open&nested=true&limit=200", null))) {
            out.add(toOrder(o, null));
            for (JsonNode leg : Json.items(o, "legs")) out.add(toOrder(leg, Json.text(o, "id")));
        }
        return out;
    }

    private static BrokerOrder toOrder(JsonNode o, String parentId) {
        return new BrokerOrder(Json.text(o, "id"), parentId, Json.text(o, "symbol"), Json.text(o, "side"),
                Json.dec(o, "qty"), Json.text(o, "type"), Json.dec(o, "limit_price"), Json.dec(o, "stop_price"),
                Json.text(o, "status"), Json.time(o, "created_at"));
    }

    @Override
    public OrderResult place(OrderRequest r) {
        JsonNode n = call("POST", "/v2/orders", buildOrderBody(r));
        return new OrderResult(Json.text(n, "id"), Json.text(n, "status"), "Order accepted by Alpaca");
    }

    static Map<String, Object> buildOrderBody(OrderRequest r) {
        boolean tp = r.takeProfit() != null;
        boolean sl = r.stopLoss() != null;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("symbol", r.symbol());
        body.put("qty", String.valueOf(r.qty()));
        body.put("side", r.side().name().toLowerCase());
        body.put("type", r.type() == OrderType.LIMIT ? "limit" : "market");
        body.put("time_in_force", r.tif().name().toLowerCase());
        if (r.type() == OrderType.LIMIT) body.put("limit_price", r.limitPrice().toPlainString());

        if (r.extendedHours()) {
            if (tp || sl) {
                throw new BrokerException("Alpaca does not accept bracket/OTO orders outside regular hours. "
                        + "Send a plain limit order and add the stop/target after the open.");
            }
            if (r.type() != OrderType.LIMIT || r.tif() != TimeInForce.DAY) {
                throw new BrokerException("Extended-hours orders on Alpaca must be DAY limit orders.");
            }
            body.put("extended_hours", true);
        }
        if (tp && sl) body.put("order_class", "bracket");
        else if (tp || sl) body.put("order_class", "oto");
        if (tp) body.put("take_profit", Map.of("limit_price", r.takeProfit().toPlainString()));
        if (sl) body.put("stop_loss", Map.of("stop_price", r.stopLoss().toPlainString()));
        return body;
    }

    @Override
    public void cancel(String orderId) {
        call("DELETE", "/v2/orders/" + Http.enc(orderId), null);
    }

    @Override
    public OrderResult closePosition(String symbol) {
        JsonNode n = call("DELETE", "/v2/positions/" + Http.enc(symbol), null);
        return new OrderResult(Json.text(n, "id"), Json.text(n, "status"), "Close order sent");
    }
}
