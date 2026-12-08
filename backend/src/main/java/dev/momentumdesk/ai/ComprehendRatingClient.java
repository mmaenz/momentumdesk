package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;
import io.micronaut.context.annotation.Value;
import io.micronaut.json.JsonMapper;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.comprehend.ComprehendClient;
import software.amazon.awssdk.services.comprehend.ComprehendClientBuilder;
import software.amazon.awssdk.services.comprehend.model.ComprehendException;
import software.amazon.awssdk.services.comprehend.model.DetectSentimentResponse;
import software.amazon.awssdk.services.comprehend.model.LanguageCode;
import software.amazon.awssdk.services.comprehend.model.SentimentScore;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Amazon Comprehend DetectSentiment. Comprehend measures the tone of the text, not its market impact, so:
 * score from (positive − negative) confidence, catalyst from keywords, and dilution / reverse split / delisting
 * news is capped at 2 (negative) however upbeat the wording.
 */
@Singleton
public class ComprehendRatingClient implements RatingClient {
    /** DetectSentiment accepts at most 5,000 bytes of UTF-8. */
    static final int MAX_BYTES = 4900;
    private final Map<String, ComprehendClient> clients = new ConcurrentHashMap<>();
    private final JsonMapper json;
    private final String endpoint;

    public ComprehendRatingClient(JsonMapper json, @Value("${app.ai.comprehend-endpoint:}") String endpoint) {
        this.json = json;
        this.endpoint = endpoint;
    }

    @Override
    public boolean supports(AiProvider provider) {
        return provider == AiProvider.COMPREHEND;
    }

    @Override
    public String complete(Config config, String system, String user) {
        throw new UnsupportedOperationException("Comprehend does not take prompts");
    }

    private ComprehendClient client(Config c) {
        String region = c.region() == null || c.region().isBlank() ? AiProvider.DEFAULT_AWS_REGION : c.region();
        return clients.computeIfAbsent(c.keyId() + "|" + region + "|" + c.apiKey().hashCode(), k -> {
            ComprehendClientBuilder b = ComprehendClient.builder()
                    .region(Region.of(region))
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(c.keyId(), c.apiKey())))
                    .httpClientBuilder(UrlConnectionHttpClient.builder()
                            .connectionTimeout(Duration.ofSeconds(10)).socketTimeout(Duration.ofSeconds(30)));
            if (!endpoint.isBlank()) b.endpointOverride(URI.create(endpoint));
            return b.build();
        });
    }

    @Override
    public String answer(Config c, NewsItem item) {
        if (c.keyId() == null || c.keyId().isBlank() || c.apiKey() == null || c.apiKey().isBlank()) {
            throw new AiException(AiException.Kind.CONFIG, "AWS access key ID and secret are required");
        }
        String text = text(item);
        DetectSentimentResponse res;
        try {
            res = client(c).detectSentiment(r -> r.text(text).languageCode(LanguageCode.EN));
        } catch (ComprehendException e) {
            throw map(e);
        } catch (SdkClientException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, "Amazon Comprehend not reachable: " + e.getMessage(), e);
        }
        AiRating r = toRating(res.sentimentAsString(), res.sentimentScore(), CatalystKeywords.detect(item.title() + "\n" + text));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("score", r.score());
        out.put("catalyst", r.catalyst());
        out.put("summary", r.summary());
        try {
            return json.writeValueAsString(out);
        } catch (Exception e) {
            throw new AiException(AiException.Kind.BAD_ANSWER, "could not encode Comprehend result");
        }
    }

    static AiException map(ComprehendException e) {
        String code = e.awsErrorDetails() == null ? "" : e.awsErrorDetails().errorCode();
        String msg = e.awsErrorDetails() == null ? e.getMessage() : e.awsErrorDetails().errorMessage();
        return switch (code) {
            case "UnrecognizedClientException", "InvalidSignatureException", "AccessDeniedException",
                 "InvalidClientTokenId", "SignatureDoesNotMatch", "ExpiredTokenException" ->
                    new AiException(AiException.Kind.AUTH, "AWS rejected the credentials (" + code + "): " + msg);
            case "ThrottlingException", "TooManyRequestsException" ->
                    new AiException(AiException.Kind.RATE_LIMIT, "Amazon Comprehend rate limit (" + code + ")");
            case "TextSizeLimitExceededException", "UnsupportedLanguageException" ->
                    new AiException(AiException.Kind.BAD_ANSWER, "Comprehend could not analyse this item (" + code + ")");
            default -> e.statusCode() >= 500
                    ? new AiException(AiException.Kind.UNAVAILABLE, "Amazon Comprehend error " + e.statusCode() + ": " + msg)
                    : new AiException(AiException.Kind.CONFIG, "Amazon Comprehend error (" + code + "): " + msg);
        };
    }

    /** Headline, summary and release text, cut to Comprehend's byte limit on a character boundary. */
    static String text(NewsItem n) {
        StringBuilder sb = new StringBuilder(n.title());
        if (n.summary() != null && !n.summary().isBlank()) sb.append("\n").append(n.summary());
        if (n.body() != null && !n.body().isBlank()) sb.append("\n").append(n.body());
        String s = sb.toString();
        if (s.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES) return s;
        int bytes = 0, i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            int len = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + len > MAX_BYTES) break;
            bytes += len;
            i += Character.charCount(cp);
        }
        return s.substring(0, i);
    }

    static AiRating toRating(String sentiment, SentimentScore s, String catalyst) {
        double pos = s == null || s.positive() == null ? 0 : s.positive();
        double neg = s == null || s.negative() == null ? 0 : s.negative();
        double net = pos - neg;
        int score;
        if ("MIXED".equals(sentiment)) score = 3;
        else if (net >= 0.6) score = 5;
        else if (net >= 0.2) score = 4;
        else if (net <= -0.6) score = 1;
        else if (net <= -0.2) score = 2;
        else score = 3;
        boolean capped = CatalystKeywords.usuallyNegative(catalyst) && score > 2;
        if (capped) score = 2;
        String summary = String.format(Locale.ROOT, "Comprehend sentiment %s (positive %.0f%%, negative %.0f%%)",
                sentiment == null ? "UNKNOWN" : sentiment, pos * 100, neg * 100)
                + (capped ? "; capped at negative: " + catalyst.toLowerCase(Locale.ROOT).replace('_', ' ') + " news." : ".");
        return new AiRating(score, catalyst, summary);
    }

    @PreDestroy
    void close() {
        clients.values().forEach(ComprehendClient::close);
    }
}
