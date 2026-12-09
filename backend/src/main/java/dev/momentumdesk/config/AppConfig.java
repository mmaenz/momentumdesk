package dev.momentumdesk.config;

import io.micronaut.context.annotation.Property;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;

/** All "app.*" settings from application.yml, resolved once at startup. */
@Singleton
public class AppConfig {

    /** API keys are not here: see system.ApiKeyService (editable in the UI, env vars as fallback). */
    public record Market(String dataUrl, String streamUrl, String snapshotFeed, String historyFeed, int streamSymbolLimit) {}

    public record Fundamentals(int cacheDays) {}


    /** Sources are NewsAdapter beans (news.source package). */
    /** maxAgeHours: older news is not stored, is deleted, and is never rated by the AI */
    public record News(int maxAgeHours) {
        public java.time.Duration maxAge() {
            return java.time.Duration.ofHours(Math.max(1, maxAgeHours));
        }
    }

    public record Brokers(String alpacaPaperUrl, String alpacaLiveUrl, String ibkrGatewayUrl,
                          boolean ibkrTrustSelfSigned, int ibkrMaxReplyConfirmations) {}

    private final Market market;
    private final int scannerCandidateLimit;
    private final Fundamentals fundamentals;
    private final News news;
    private final Brokers brokers;

    public AppConfig(
            @Value("${app.market.data-url}") String dataUrl,
            @Value("${app.market.stream-url}") String streamUrl,
            @Value("${app.market.snapshot-feed:iex}") String snapshotFeed,
            @Value("${app.market.history-feed:sip}") String historyFeed,
            @Value("${app.market.stream-symbol-limit:30}") int streamSymbolLimit,
            @Value("${app.scanner.candidate-limit:100}") int candidateLimit,
            @Value("${app.fundamentals.cache-days:7}") int cacheDays,
            @Value("${app.news.max-age-hours:72}") int newsMaxAgeHours,
            @Value("${app.alpaca.paper-url}") String paperUrl,
            @Value("${app.alpaca.live-url}") String liveUrl,
            @Value("${app.ibkr.gateway-url}") String gatewayUrl,
            @Value("${app.ibkr.trust-self-signed:true}") boolean trustSelfSigned,
            @Value("${app.ibkr.max-reply-confirmations:5}") int maxReplies) {
        this.market = new Market(dataUrl, streamUrl, snapshotFeed, historyFeed, streamSymbolLimit);
        this.scannerCandidateLimit = candidateLimit;
        this.fundamentals = new Fundamentals(cacheDays);
        this.news = new News(newsMaxAgeHours);
        this.brokers = new Brokers(paperUrl, liveUrl, gatewayUrl, trustSelfSigned, maxReplies);
    }


    public Market market() { return market; }
    public int scannerCandidateLimit() { return scannerCandidateLimit; }
    public Fundamentals fundamentals() { return fundamentals; }
    public News news() { return news; }
    public Brokers brokers() { return brokers; }

    public static Duration days(int d) {
        return Duration.ofDays(Math.max(1, d));
    }
}
