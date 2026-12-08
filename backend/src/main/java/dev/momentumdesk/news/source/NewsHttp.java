package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** HTTP for news adapters: gzip, timeouts, redirects, a neutral User-Agent (no personal data). */
@Singleton
public class NewsHttp {
    public static final String USER_AGENT = "Mozilla/5.0 (compatible; MomentumDesk/1.0; self-hosted news reader)";
    private static final String FEED_ACCEPT = "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.5";
    private static final Pattern CHARSET = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public static final class HttpStatusException extends IOException {
        public final int status;

        HttpStatusException(int status, String url) {
            super("HTTP " + status + " from " + URI.create(url).getHost());
            this.status = status;
        }
    }

    public byte[] feed(String url) throws IOException, InterruptedException {
        return get(url, FEED_ACCEPT, Map.of()).body();
    }

    public byte[] feed(String url, Map<String, String> headers) throws IOException, InterruptedException {
        return get(url, FEED_ACCEPT, headers).body();
    }

    /** HTML or text page as a String (charset from Content-Type, UTF-8 otherwise). */
    public String page(String url) throws IOException, InterruptedException {
        Fetched f = get(url, "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5", Map.of());
        Charset cs = StandardCharsets.UTF_8;
        Matcher m = CHARSET.matcher(f.contentType());
        if (m.find()) {
            try {
                cs = Charset.forName(m.group(1));
            } catch (Exception ignored) {
                // unknown charset: keep UTF-8
            }
        }
        return new String(f.body(), cs);
    }

    public String text(String url, Map<String, String> headers) throws IOException, InterruptedException {
        return new String(get(url, "text/csv,text/plain,*/*;q=0.5", headers).body(), StandardCharsets.UTF_8);
    }

    record Fetched(byte[] body, String contentType) {}

    private Fetched get(String url, String accept, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", USER_AGENT)
                .header("Accept", accept)
                .header("Accept-Encoding", "gzip");
        headers.forEach(b::header); // may override User-Agent (SEC requires a contact)
        HttpResponse<byte[]> res = client.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() / 100 != 2) throw new HttpStatusException(res.statusCode(), url);
        byte[] body = res.body();
        boolean gzip = res.headers().firstValue("Content-Encoding").map(v -> v.toLowerCase().contains("gzip")).orElse(false)
                || body.length > 2 && (body[0] & 0xff) == 0x1f && (body[1] & 0xff) == 0x8b;
        if (gzip) {
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                body = in.readNBytes(20 * 1024 * 1024);
            }
        }
        return new Fetched(body, res.headers().firstValue("Content-Type").orElse(""));
    }
}
