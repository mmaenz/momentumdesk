package dev.momentumdesk.ai;

import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** JSON POST for the REST-based providers, mapping failures to AiException. */
@Singleton
public class AiHttp {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final JsonMapper json;
    /** headers of the last response on this thread, for usage tracking (see captured()) */
    private static final ThreadLocal<java.net.http.HttpHeaders> LAST = new ThreadLocal<>();

    public static void clearCaptured() {
        LAST.remove();
    }

    /** Headers of the last provider response on this thread since clearCaptured(), if any. */
    public static java.util.Optional<java.net.http.HttpHeaders> captured() {
        return java.util.Optional.ofNullable(LAST.get());
    }

    public AiHttp(JsonMapper json) {
        this.json = json;
    }

    public JsonNode post(String provider, String url, Map<String, String> headers, Object body, int timeoutSeconds) {
        return send(provider, url, headers, body, timeoutSeconds);
    }

    public JsonNode get(String provider, String url, Map<String, String> headers, int timeoutSeconds) {
        return send(provider, url, headers, null, timeoutSeconds);
    }

    private JsonNode send(String provider, String url, Map<String, String> headers, Object body, int timeoutSeconds) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new AiException(AiException.Kind.CONFIG, "invalid URL: " + url);
        }
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Accept", "application/json");
            if (body == null) b.GET();
            else b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
            headers.forEach(b::header);
            HttpResponse<byte[]> res = client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            LAST.set(res.headers());
            String text = new String(res.body(), StandardCharsets.UTF_8);
            if (res.statusCode() / 100 != 2) throw AiException.forStatus(res.statusCode(), provider, text);
            try {
                return json.readValue(res.body(), JsonNode.class);
            } catch (Exception e) {
                throw new AiException(AiException.Kind.UNAVAILABLE, provider + " returned no JSON (is the URL right?)");
            }
        } catch (HttpTimeoutException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, provider + " did not answer in " + timeoutSeconds + " s", e);
        } catch (ConnectException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, provider + " not reachable at " + uri.getHost() + ":" + uri.getPort(), e);
        } catch (IOException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, provider + " request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException(AiException.Kind.UNAVAILABLE, "interrupted", e);
        }
    }
}
