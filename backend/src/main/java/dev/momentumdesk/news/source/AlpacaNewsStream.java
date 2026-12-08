package dev.momentumdesk.news.source;

import dev.momentumdesk.common.Json;
import dev.momentumdesk.news.FeedParser;
import dev.momentumdesk.news.NewsService;
import dev.momentumdesk.news.source.NewsAdapter.Draft;
import dev.momentumdesk.news.source.NewsAdapter.Kind;
import dev.momentumdesk.system.ApiKey;
import dev.momentumdesk.system.ApiKeyService;
import dev.momentumdesk.system.ApiKeysChanged;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * Alpaca's realtime news WebSocket: every story arrives within seconds instead of with the next poll of
 * {@link AlpacaNewsAdapter} (which then only backfills every 5 minutes). Stories go through the same duplicate checks
 * as polled ones ({@link NewsService#ingest}), so a story from both paths, or an update Alpaca sends again, is stored
 * and rated once.
 * <p>
 * Alpaca allows a single connection per endpoint on many plans; if this one is refused (error 406), polling every
 * 45 seconds takes over and the stream is tried again after 15 minutes. Runs only while the Alpaca news source is
 * enabled and the instance-wide Alpaca data keys are set.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class AlpacaNewsStream {
    private static final Logger log = LoggerFactory.getLogger(AlpacaNewsStream.class);
    private static final Duration LIMIT_RETRY = Duration.ofMinutes(15);

    private final ApiKeyService keys;
    private final NewsService news;
    private final AlpacaNewsAdapter adapter;
    private final JsonMapper json;
    private final String url;

    private volatile WebSocket socket;
    private volatile boolean live;
    private volatile String status = "not started";
    /** no connection attempt before this (backoff, connection limit, bad keys) */
    private volatile Instant notBefore = Instant.EPOCH;
    private volatile int generation;
    private int backoffSeconds = 5;

    public AlpacaNewsStream(ApiKeyService keys, NewsService news, AlpacaNewsAdapter adapter, JsonMapper json,
                            @Value("${app.market.news-stream-url:`wss://stream.data.alpaca.markets/v1beta1/news`}") String url) {
        this.keys = keys;
        this.news = news;
        this.adapter = adapter;
        this.json = json;
        this.url = url;
    }

    /** True while authenticated and subscribed: the poll then only backfills. */
    public boolean live() {
        return live;
    }

    public String status() {
        return status;
    }

    @EventListener
    void keysChanged(ApiKeysChanged e) {
        if (e.changed().contains(ApiKey.ALPACA_DATA_KEY) || e.changed().contains(ApiKey.ALPACA_DATA_SECRET)) {
            close("keys changed");
            notBefore = Instant.EPOCH;
            backoffSeconds = 5;
        }
    }

    /** Connects or disconnects to match the settings (source enabled, keys set). */
    @Scheduled(initialDelay = "15s", fixedDelay = "15s")
    synchronized void supervise() {
        boolean wanted = news.enabled(adapter) && keys.alpacaConfigured();
        if (!wanted) {
            if (socket != null) close("source disabled");
            status = news.enabled(adapter) ? "off (no Alpaca API key)" : "off (source disabled)";
            return;
        }
        if (socket != null || Instant.now().isBefore(notBefore)) return;
        connect();
    }

    @PreDestroy
    void stop() {
        close("shutdown");
    }

    private synchronized void close(String why) {
        generation++;
        live = false;
        WebSocket ws = socket;
        socket = null;
        if (ws != null) ws.abort();
        status = "off (" + why + ")";
    }

    private void connect() {
        int gen = ++generation;
        status = "connecting";
        // auth with headers during the handshake: no auth message to race against Alpaca's 10-second auth timeout
        HttpClient.newHttpClient().newWebSocketBuilder()
                .header("APCA-API-KEY-ID", Objects.toString(keys.get(ApiKey.ALPACA_DATA_KEY), ""))
                .header("APCA-API-SECRET-KEY", Objects.toString(keys.get(ApiKey.ALPACA_DATA_SECRET), ""))
                .buildAsync(URI.create(url), new Listener(gen))
                .whenComplete((ws, err) -> {
                    if (err != null && gen == generation) {
                        log.warn("News stream connect failed: {}", err.getMessage());
                        retryLater(gen, null);
                    }
                });
    }

    private synchronized void retryLater(int gen, Duration wait) {
        if (gen != generation) return;
        live = false;
        socket = null;
        Duration d = wait != null ? wait : Duration.ofSeconds(backoffSeconds);
        if (wait == null) backoffSeconds = Math.min(backoffSeconds * 2, 300);
        notBefore = Instant.now().plus(d);
        if (!status.startsWith("refused") && !status.startsWith("auth failed")) status = "reconnecting in " + d.toSeconds() + "s";
    }

    private void handle(int gen, WebSocket ws, String text) {
        List<Draft> drafts = new ArrayList<>();
        try {
            JsonNode root = json.readValue(text, JsonNode.class);
            for (JsonNode m : root.isArray() ? Json.items(root) : List.of(root)) {
                switch (Objects.toString(Json.text(m, "T"), "")) {
                    case "success" -> {
                        if ("authenticated".equals(Json.text(m, "msg"))) {
                            ws.sendText("{\"action\":\"subscribe\",\"news\":[\"*\"]}", true);
                        }
                    }
                    case "subscription" -> {
                        live = true;
                        backoffSeconds = 5;
                        status = "streaming";
                        log.info("News stream live ({})", url);
                    }
                    case "error" -> onError(gen, ws, Json.lng(m, "code"), Json.text(m, "msg"));
                    case "n" -> {
                        Draft d = draft(m);
                        if (d != null) drafts.add(d);
                    }
                    default -> { }
                }
            }
        } catch (Exception e) {
            log.debug("Bad news stream message: {}", e.getMessage());
        }
        if (!drafts.isEmpty()) news.ingest(adapter, drafts);
    }

    /** A news message as the poll's adapter would have made it (same title cleanup, same URL: stored once). */
    static Draft draft(JsonNode m) {
        String headline = Json.text(m, "headline"), link = Json.text(m, "url");
        if (headline == null || headline.isBlank() || link == null || link.isBlank()) return null;
        List<String> symbols = Json.items(m, "symbols").stream().map(JsonNode::coerceStringValue).toList();
        Instant created = Json.time(m, "created_at");
        return new Draft(FeedParser.decodeEntities(headline), link, AlpacaNewsAdapter.summary(Json.text(m, "summary")), null,
                symbols, created == null ? Instant.now() : created, Kind.NEWS);
    }

    private void onError(int gen, WebSocket ws, long code, String msg) {
        log.warn("News stream error {}: {}", code, msg);
        if (code == 406) {
            // connection limit of the plan (e.g. the market stream uses it): polling covers the news meanwhile
            status = "refused by Alpaca (connection limit), polling every 45 s; next try in 15 min";
            retryLater(gen, LIMIT_RETRY);
        } else if (code == 402 || code == 409) {
            status = "auth failed (" + msg + "), polling; retry when the keys change";
            retryLater(gen, Duration.ofDays(3650));
        } else {
            status = "error " + code + ": " + msg;
            return;
        }
        synchronized (this) {
            if (gen == generation) generation++; // the close that follows must not shorten the wait
        }
        ws.abort();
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
                ws.abort();
                return;
            }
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
                handle(gen, ws, msg);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (gen == generation) {
                log.info("News stream closed {} {}", code, reason);
                retryLater(gen, null);
            }
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            if (gen == generation) {
                log.warn("News stream failure: {}", error.getMessage());
                retryLater(gen, null);
            }
        }
    }
}
