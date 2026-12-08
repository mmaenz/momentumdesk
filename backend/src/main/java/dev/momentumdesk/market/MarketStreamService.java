package dev.momentumdesk.market;

import dev.momentumdesk.common.Json;
import dev.momentumdesk.config.AppConfig;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Trade;
import dev.momentumdesk.realtime.Hub;
import dev.momentumdesk.system.ApiKey;
import dev.momentumdesk.system.ApiKeyService;
import dev.momentumdesk.system.ApiKeysChanged;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.annotation.PreDestroy;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/**
 * Realtime trades and minute bars from Alpaca's market data WebSocket, relayed to browsers on
 * /topic/trades/{SYMBOL} and /topic/bars/{SYMBOL}. The free IEX feed allows 30 symbols, so the
 * subscription set is chosen by priority: price alerts, symbols users have open, then scanner leaders.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class MarketStreamService {
    private static final Logger log = LoggerFactory.getLogger(MarketStreamService.class);

    public interface TradeListener {
        void onTrade(Trade trade);
    }

    private final AppConfig.Market cfg;
    private final Hub hub;
    private final JsonMapper json;
    private final ApiKeyService keys;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "market-stream");
        t.setDaemon(true);
        return t;
    });
    private final List<TradeListener> listeners = new CopyOnWriteArrayList<>();
    private final Set<String> subscribed = ConcurrentHashMap.newKeySet();
    private final Map<String, Instant> focus = new ConcurrentHashMap<>();
    private final Map<String, Double> lastPrice = new ConcurrentHashMap<>();
    private volatile Set<String> alertSymbols = Set.of();
    private volatile List<String> scannerSymbols = List.of();

    private volatile WebSocket socket;
    private volatile boolean authenticated;
    private volatile boolean authFailed;
    private volatile String status = "not started";
    private volatile int generation;
    private int backoffSeconds = 2;

    public MarketStreamService(AppConfig config, Hub hub, JsonMapper json, ApiKeyService keys) {
        this.keys = keys;
        this.cfg = config.market();
        this.hub = hub;
        this.json = json;
    }

    public void addListener(TradeListener l) {
        listeners.add(l);
    }

    public Optional<Double> lastPrice(String symbol) {
        return Optional.ofNullable(lastPrice.get(symbol));
    }

    public String status() {
        return status;
    }

    public Set<String> subscribedSymbols() {
        return Set.copyOf(subscribed);
    }

    @EventListener
    void start(StartupEvent e) {
        scheduler.execute(this::restart);
    }

    @EventListener
    void keysChanged(ApiKeysChanged e) {
        if (e.changed().contains(ApiKey.ALPACA_DATA_KEY) || e.changed().contains(ApiKey.ALPACA_DATA_SECRET)) {
            scheduler.execute(this::restart);
        }
    }

    /** (Re)connects with the current keys, or stays idle when none are configured. */
    private void restart() {
        WebSocket old = socket;
        socket = null;
        authenticated = false;
        authFailed = false;
        subscribed.clear();
        generation++;
        if (old != null) old.abort();
        backoffSeconds = 2;
        if (!keys.alpacaConfigured()) {
            status = "disabled (no Alpaca API key; add one in Settings → API keys)";
            return;
        }
        connect();
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
        WebSocket ws = socket;
        if (ws != null) ws.abort();
    }

    private void connect() {
        status = "connecting";
        int gen = generation;
        HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(cfg.streamUrl()), new Listener(gen))
                .whenComplete((ws, err) -> {
                    if (gen != generation) {
                        if (ws != null) ws.abort(); // keys changed meanwhile
                    } else if (err != null) {
                        log.warn("Market stream connect failed: {}", err.getMessage());
                        reconnectLater(gen);
                    }
                    // the socket itself is taken in Listener.onOpen: Alpaca's "connected" message (answered with
                    // the auth message) can arrive before this future completes
                });
    }

    private void reconnectLater(int gen) {
        if (gen != generation) return;
        authenticated = false;
        subscribed.clear();
        if (authFailed || scheduler.isShutdown()) return;
        status = "reconnecting in " + backoffSeconds + "s";
        scheduler.schedule(() -> {
            if (gen == generation) connect();
        }, backoffSeconds, TimeUnit.SECONDS);
        backoffSeconds = Math.min(backoffSeconds * 2, 60);
    }

    private synchronized void send(Object msg) {
        WebSocket ws = socket;
        if (ws == null) {
            log.warn("Market stream: not connected, message dropped");
            return;
        }
        try {
            ws.sendText(json.writeValueAsString(msg), true).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Market stream send failed: {}", e.getMessage());
        }
    }

    /** A user opened a chart for this symbol; keep it streaming for 15 minutes. */
    public void focus(String symbol) {
        focus.put(symbol.toUpperCase(), Instant.now().plusSeconds(900));
        scheduler.execute(this::sync);
    }

    public void setAlertSymbols(Set<String> symbols) {
        alertSymbols = Set.copyOf(symbols);
        scheduler.execute(this::sync);
    }

    public void setScannerSymbols(List<String> symbols) {
        scannerSymbols = List.copyOf(symbols);
        scheduler.execute(this::sync);
    }

    private Set<String> desired() {
        Instant now = Instant.now();
        focus.entrySet().removeIf(e -> e.getValue().isBefore(now));
        LinkedHashSet<String> want = new LinkedHashSet<>(alertSymbols);
        focus.entrySet().stream().sorted(Map.Entry.<String, Instant>comparingByValue().reversed())
                .forEach(e -> want.add(e.getKey()));
        want.addAll(scannerSymbols);
        LinkedHashSet<String> limited = new LinkedHashSet<>();
        for (String s : want) {
            if (limited.size() >= Math.max(1, cfg.streamSymbolLimit())) break;
            limited.add(s);
        }
        return limited;
    }

    private void sync() {
        if (!authenticated) return;
        Set<String> want = desired();
        List<String> remove = subscribed.stream().filter(s -> !want.contains(s)).toList();
        List<String> add = want.stream().filter(s -> !subscribed.contains(s)).toList();
        if (!remove.isEmpty()) {
            send(Map.of("action", "unsubscribe", "trades", remove, "bars", remove, "updatedBars", remove));
            remove.forEach(subscribed::remove);
        }
        if (!add.isEmpty()) {
            send(Map.of("action", "subscribe", "trades", add, "bars", add, "updatedBars", add));
            subscribed.addAll(add);
        }
    }

    private void handle(String text) {
        try {
            JsonNode root = json.readValue(text, JsonNode.class);
            List<JsonNode> messages = root.isArray() ? Json.items(root) : List.of(root);
            for (JsonNode m : messages) {
                switch (Objects.toString(Json.text(m, "T"), "")) {
                    case "success" -> onSuccess(Json.text(m, "msg"));
                    case "error" -> onError(m);
                    case "t" -> onTrade(m);
                    case "b", "u" -> onBar(m);
                    default -> { }
                }
            }
        } catch (Exception e) {
            log.debug("Bad stream message: {}", e.getMessage());
        }
    }

    private void onSuccess(String msg) {
        if ("connected".equals(msg)) {
            String key = keys.get(ApiKey.ALPACA_DATA_KEY), secret = keys.get(ApiKey.ALPACA_DATA_SECRET);
            if (key != null && secret != null) send(Map.of("action", "auth", "key", key, "secret", secret));
        } else if ("authenticated".equals(msg)) {
            authenticated = true;
            backoffSeconds = 2;
            status = "streaming";
            log.info("Market stream authenticated ({})", cfg.streamUrl());
            scheduler.execute(this::sync);
        }
    }

    private void onError(JsonNode m) {
        long code = Json.lng(m, "code");
        String msg = Json.text(m, "msg");
        log.warn("Market stream error {}: {}", code, msg);
        status = "error " + code + ": " + msg;
        if (code == 402) authFailed = true; // bad credentials: don't hammer the server
    }

    private void onTrade(JsonNode m) {
        Trade t = new Trade(Json.text(m, "S"), Json.dbl(m, "p"), Json.lng(m, "s"), Json.time(m, "t"));
        lastPrice.put(t.symbol(), t.price());
        hub.publish("/topic/trades/" + t.symbol(), t);
        for (TradeListener l : listeners) {
            try {
                l.onTrade(t);
            } catch (Exception e) {
                log.warn("Trade listener failed: {}", e.getMessage());
            }
        }
    }

    private void onBar(JsonNode m) {
        Bar bar = new Bar(Json.time(m, "t"), Json.dbl(m, "o"), Json.dbl(m, "h"), Json.dbl(m, "l"), Json.dbl(m, "c"),
                Json.lng(m, "v"), Json.dbl(m, "vw"));
        hub.publish("/topic/bars/" + Json.text(m, "S"), bar);
    }

    private class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();
        private final int gen;

        Listener(int gen) {
            this.gen = gen;
        }

        @Override
        public void onOpen(WebSocket ws) {
            if (gen != generation) {
                ws.abort(); // keys changed meanwhile
                return;
            }
            // before the first message: "connected" must be answered with the auth message within 10 seconds, or
            // Alpaca closes the connection (1006, without an error message)
            socket = ws;
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            if (gen != generation) return null;
            buf.append(data);
            if (last) {
                String msg = buf.toString();
                buf.setLength(0);
                handle(msg);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (gen != generation) return null;
            log.warn("Market stream closed {} {}", code, reason);
            socket = null;
            reconnectLater(gen);
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            if (gen != generation) return;
            log.warn("Market stream failure: {}", error.getMessage());
            socket = null;
            reconnectLater(gen);
        }
    }
}
