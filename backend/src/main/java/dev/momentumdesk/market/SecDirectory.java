package dev.momentumdesk.market;

import dev.momentumdesk.common.Json;
import dev.momentumdesk.common.JsonHttp;
import dev.momentumdesk.system.ApiKeyService;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.scheduling.annotation.Scheduled;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Ticker ↔ CIK mapping from the SEC's company_tickers.json, refreshed daily. */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class SecDirectory {
    private static final Logger log = LoggerFactory.getLogger(SecDirectory.class);

    public record Company(long cik, String ticker, String name) {}

    private final JsonHttp http;
    private final ApiKeyService keys;
    private final Map<String, Company> byTicker = new ConcurrentHashMap<>();
    private final Map<Long, Company> byCik = new ConcurrentHashMap<>();

    public SecDirectory(JsonHttp http, ApiKeyService keys) {
        this.http = http;
        this.keys = keys;
    }

    /** GET with the SEC-mandated User-Agent. */
    public JsonNode get(String url) {
        return http.get(url, Map.of("User-Agent", keys.secUserAgent()));
    }

    @Scheduled(initialDelay = "1s", fixedDelay = "24h")
    void refresh() {
        try {
            for (Map.Entry<String, JsonNode> e : Json.fields(get("https://www.sec.gov/files/company_tickers.json"))) {
                JsonNode v = e.getValue();
                Company c = new Company(Json.lng(v, "cik_str"), Json.text(v, "ticker").toUpperCase(), Json.text(v, "title"));
                byTicker.putIfAbsent(c.ticker(), c);
                byCik.putIfAbsent(c.cik(), c);
            }
            log.info("SEC directory loaded: {} tickers", byTicker.size());
        } catch (Exception e) {
            log.warn("SEC directory refresh failed: {}", e.getMessage());
        }
    }

    public Optional<Company> byTicker(String ticker) {
        return Optional.ofNullable(byTicker.get(ticker.toUpperCase()));
    }

    public Optional<Company> byCik(long cik) {
        return Optional.ofNullable(byCik.get(cik));
    }

    public boolean loaded() {
        return !byTicker.isEmpty();
    }
}
