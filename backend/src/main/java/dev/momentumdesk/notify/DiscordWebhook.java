package dev.momentumdesk.notify;

import dev.momentumdesk.news.NewsItem;
import io.micronaut.json.JsonMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Posts to a Discord webhook. Only real Discord webhook URLs are accepted (no other hosts: the server would otherwise
 * post wherever a user points it). Mentions are switched off, so text from a news item can't ping @everyone.
 */
@Singleton
public class DiscordWebhook {
    static final Pattern URL = Pattern.compile(
            "https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api(?:/v\\d+)?/webhooks/\\d{5,25}/[A-Za-z0-9_-]{20,100}");
    private static final int GREEN = 0x2E9E5B;
    private static final int BRIGHT_GREEN = 0x22C55E;
    private static final long MAX_RETRY_WAIT_MS = 10_000;

    /** A send that did not work; message is shown to the user. */
    public static class SendException extends RuntimeException {
        public SendException(String message) {
            super(message);
        }
    }

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final JsonMapper json;

    public DiscordWebhook(JsonMapper json) {
        this.json = json;
    }

    public static boolean valid(String url) {
        return url != null && URL.matcher(url).matches();
    }

    /** "…" and the last 4 characters of the URL, to recognize it without showing it. */
    static String hint(String url) {
        return "…" + url.substring(url.length() - 4);
    }

    static String scoreLabel(int score) {
        return switch (score) {
            case 5 -> "5/5 very positive";
            case 4 -> "4/5 positive";
            case 3 -> "3/5 neutral";
            case 2 -> "2/5 negative";
            default -> score + "/5 very negative";
        };
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        s = s.strip();
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    /** The message for one rated item (Discord limits: title 256, description 4096, field 1024). */
    static Map<String, Object> message(NewsItem item, int score, String catalyst, String summary) {
        Map<String, Object> embed = new LinkedHashMap<>();
        embed.put("title", cut(item.title(), 256));
        if (item.url() != null && item.url().startsWith("http")) embed.put("url", item.url());
        String text = summary != null && !summary.isBlank() ? summary : item.summary();
        if (text != null && !text.isBlank()) embed.put("description", cut(text, 1000));
        embed.put("color", score >= 5 ? BRIGHT_GREEN : GREEN);
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(field("Symbols", cut(String.join(", ", item.symbolList()), 1024)));
        fields.add(field("Rating", scoreLabel(score)));
        if (catalyst != null && !catalyst.isBlank()) fields.add(field("Catalyst", catalyst.replace('_', ' ').toLowerCase(Locale.ROOT)));
        embed.put("fields", fields);
        embed.put("footer", Map.of("text", cut(item.source(), 200)));
        embed.put("timestamp", item.publishedAt().toString());
        return payload(embed);
    }

    static Map<String, Object> testMessage() {
        Map<String, Object> embed = new LinkedHashMap<>();
        embed.put("title", "MomentumDesk test message");
        embed.put("description", "Discord notifications are set up. Positive news matching your filters will appear here.");
        embed.put("color", GREEN);
        embed.put("timestamp", Instant.now().toString());
        return payload(embed);
    }

    private static Map<String, Object> field(String name, String value) {
        return Map.of("name", name, "value", value == null || value.isBlank() ? "-" : value, "inline", true);
    }

    private static Map<String, Object> payload(Map<String, Object> embed) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("username", "MomentumDesk");
        p.put("allowed_mentions", Map.of("parse", List.of()));
        p.put("embeds", List.of(embed));
        return p;
    }

    /** Sends the message; one retry after a rate limit (429). Throws SendException with a readable reason. */
    public void send(String url, Map<String, Object> message) {
        if (!valid(url)) throw new SendException("Not a Discord webhook URL");
        byte[] body;
        try {
            body = json.writeValueAsBytes(message);
        } catch (IOException e) {
            throw new SendException("Could not build the message: " + e.getMessage());
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> res;
            try {
                res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new SendException("Discord not reachable: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SendException("interrupted");
            }
            int st = res.statusCode();
            if (st / 100 == 2) return;
            if (st == 429 && attempt == 0) {
                sleep(retryAfterMs(res));
                continue;
            }
            throw new SendException(switch (st) {
                case 401, 403, 404 -> "Discord rejected the webhook (HTTP " + st + "): it was deleted or the URL is wrong";
                case 429 -> "Discord rate limit (HTTP 429)";
                default -> "Discord answered HTTP " + st + ": " + cut(res.body(), 200);
            });
        }
    }

    private static long retryAfterMs(HttpResponse<String> res) {
        try {
            double s = Double.parseDouble(res.headers().firstValue("Retry-After").orElse("1"));
            return Math.min(MAX_RETRY_WAIT_MS, Math.max(250, (long) (s * 1000)));
        } catch (NumberFormatException e) {
            return 1000;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
