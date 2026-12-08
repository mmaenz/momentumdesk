package dev.momentumdesk.common;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.net.Socket;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

public final class Http {
    private static final HttpClient DEFAULT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static volatile HttpClient insecure;

    private Http() {}

    public static HttpClient client() {
        return DEFAULT;
    }

    /**
     * Client that accepts self-signed certificates and skips hostname checks.
     * Only used for the locally hosted IBKR Client Portal gateway.
     */
    public static HttpClient insecureClient() {
        if (insecure == null) {
            synchronized (Http.class) {
                if (insecure == null) insecure = buildInsecure();
            }
        }
        return insecure;
    }

    private static HttpClient buildInsecure() {
        try {
            TrustManager trustAll = new X509ExtendedTrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a, Socket s) {}
                public void checkServerTrusted(X509Certificate[] c, String a, Socket s) {}
                public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) {}
                public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) {}
                public void checkClientTrusted(X509Certificate[] c, String a) {}
                public void checkServerTrusted(X509Certificate[] c, String a) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{trustAll}, null);
            return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).sslContext(ctx).build();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot build TLS context", e);
        }
    }

    /** "a=1&b=x%20y" from an ordered map; null values are skipped. */
    public static String query(Map<String, ?> params) {
        return params.entrySet().stream().filter(e -> e.getValue() != null)
                .map(e -> enc(e.getKey()) + "=" + enc(String.valueOf(e.getValue())))
                .collect(Collectors.joining("&"));
    }

    public static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
