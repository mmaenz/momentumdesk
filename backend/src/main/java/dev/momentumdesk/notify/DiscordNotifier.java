package dev.momentumdesk.notify;

import dev.momentumdesk.ai.NewsRated;
import dev.momentumdesk.ai.RatingPriceFilter;
import dev.momentumdesk.broker.CredentialCipher;
import dev.momentumdesk.news.NewsItem;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Posts positive news to the instance's Discord webhook (Settings → Discord notifications, admin), e.g. the news channel
 * of a Discord server. Triggered by every stored rating, shared or a user's own; each item is posted at most once.
 * Sending runs on one background thread, so ratings never wait for Discord and messages go out one after another
 * (Discord rate-limits webhooks).
 */
@Singleton
public class DiscordNotifier {
    private static final Logger log = LoggerFactory.getLogger(DiscordNotifier.class);

    private final DiscordStore store;
    private final DiscordWebhook webhook;
    private final CredentialCipher cipher;
    private final RatingPriceFilter prices;
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "discord-notifier");
        t.setDaemon(true);
        return t;
    });

    public DiscordNotifier(DiscordStore store, DiscordWebhook webhook, CredentialCipher cipher, RatingPriceFilter prices) {
        this.store = store;
        this.webhook = webhook;
        this.cipher = cipher;
        this.prices = prices;
    }

    @EventListener
    void rated(NewsRated e) {
        if (e.score() < 4 || e.item().id() == null || e.item().symbolList().isEmpty()) return;
        try {
            sender.execute(() -> deliver(e));
        } catch (RejectedExecutionException ex) {
            // shutting down
        }
    }

    @PreDestroy
    void close() {
        sender.shutdownNow();
    }

    /** Why the item is not posted ("off", "score", "age"), or null; the price range is checked after this. */
    static String skipReason(DiscordSettings s, NewsItem item, int score, Instant now) {
        if (!s.active()) return "off";
        if (score < s.minScore()) return "score";
        if (item.publishedAt().isBefore(now.minus(Duration.ofMinutes(s.maxAgeMinutes())))) return "age";
        return null;
    }

    private void deliver(NewsRated e) {
        NewsItem item = e.item();
        try {
            DiscordSettings s = store.get();
            if (skipReason(s, item, e.score(), Instant.now()) != null) return;
            if ((s.minPrice() != null || s.maxPrice() != null) && !prices.inRange(item,
                    s.minPrice() == null ? 0 : s.minPrice().doubleValue(),
                    s.maxPrice() == null ? Double.MAX_VALUE : s.maxPrice().doubleValue())) return;
            if (!store.claim(item.id())) return;
            send(s, DiscordWebhook.message(item, e.score(), e.catalyst(), e.summary()));
        } catch (Exception ex) {
            log.warn("Discord notification for news {} failed: {}", item.id(), ex.getMessage());
        }
    }

    /** Sends to the webhook and records the result. Throws SendException (message for the admin). */
    public void send(DiscordSettings s, Map<String, Object> message) {
        String url = cipher.decrypt(s.webhookEnc(), DiscordSettings.AAD);
        try {
            webhook.send(url, message);
            store.result(null);
        } catch (DiscordWebhook.SendException ex) {
            store.result(ex.getMessage());
            throw ex;
        }
    }
}
