package dev.momentumdesk.notify;

import dev.momentumdesk.news.NewsItem;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DiscordTest {
    private static final Instant NOW = Instant.parse("2026-12-08T15:00:00Z");

    private static NewsItem item(Instant published) {
        return new NewsItem(1L, "GlobeNewswire", "globenewswire", "PRESS_RELEASE", "ACME wins FDA approval",
                "https://example.com/acme", "Release text", null, ",ACME,ACMW,", published, null);
    }

    @Test
    void acceptsOnlyDiscordWebhookUrls() {
        String token = "abcDEF123_-abcDEF123_-abcDEF123_-abcDEF123_-abcDEF123_-abcDEF123_";
        assertTrue(DiscordWebhook.valid("https://discord.com/api/webhooks/123456789012345678/" + token));
        assertTrue(DiscordWebhook.valid("https://discordapp.com/api/webhooks/123456789012345678/" + token));
        assertTrue(DiscordWebhook.valid("https://ptb.discord.com/api/v10/webhooks/123456789012345678/" + token));
        assertFalse(DiscordWebhook.valid("http://discord.com/api/webhooks/123456789012345678/" + token));
        assertFalse(DiscordWebhook.valid("https://discord.com.evil.io/api/webhooks/123456789012345678/" + token));
        assertFalse(DiscordWebhook.valid("https://evil.io/?https://discord.com/api/webhooks/123456789012345678/" + token));
        assertFalse(DiscordWebhook.valid("https://discord.com/api/webhooks/123456789012345678/" + token + "/../x"));
        assertFalse(DiscordWebhook.valid("https://192.168.1.20/api/webhooks/123456789012345678/" + token));
        assertFalse(DiscordWebhook.valid(null));
        assertEquals("…abcd", DiscordWebhook.hint("https://discord.com/api/webhooks/1/xyzabcd"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void messageHasNoMentionsAndRespectsLimits() {
        NewsItem n = new NewsItem(1L, "Src", "src", "NEWS", "@everyone " + "x".repeat(400), "javascript:alert(1)",
                null, null, ",ACME,", NOW, null);
        Map<String, Object> m = DiscordWebhook.message(n, 5, "FDA_APPROVAL", "y".repeat(5000));
        assertEquals(Map.of("parse", List.of()), m.get("allowed_mentions"));
        Map<String, Object> e = ((List<Map<String, Object>>) m.get("embeds")).getFirst();
        assertEquals(256, ((String) e.get("title")).length());
        assertEquals(1000, ((String) e.get("description")).length());
        assertFalse(e.containsKey("url"), "only http(s) links");
        List<Map<String, Object>> fields = (List<Map<String, Object>>) e.get("fields");
        assertEquals("5/5 very positive", fields.get(1).get("value"));
        assertEquals("fda approval", fields.get(2).get("value"));
    }

    @Test
    void filtersByStateScoreAndAge() {
        DiscordSettings on = new DiscordSettings("x", "…", true, 4, 60, null, null, null, null);
        assertNull(DiscordNotifier.skipReason(on, item(NOW.minusSeconds(600)), 4, NOW));
        assertEquals("off", DiscordNotifier.skipReason(DiscordSettings.defaults(), item(NOW), 5, NOW));
        assertEquals("score", DiscordNotifier.skipReason(on, item(NOW), 3, NOW));
        assertEquals("age", DiscordNotifier.skipReason(on, item(NOW.minusSeconds(3700)), 5, NOW));
        DiscordSettings veryPositive = new DiscordSettings("x", "…", true, 5, 60, null, null, null, null);
        assertEquals("score", DiscordNotifier.skipReason(veryPositive, item(NOW), 4, NOW));
    }
}
