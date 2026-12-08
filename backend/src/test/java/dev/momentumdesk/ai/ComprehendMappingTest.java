package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.comprehend.model.SentimentScore;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class ComprehendMappingTest {
    static SentimentScore s(double pos, double neg) {
        return SentimentScore.builder().positive((float) pos).negative((float) neg)
                .neutral((float) Math.max(0, 1 - pos - neg)).mixed(0f).build();
    }

    @Test
    void sentimentMapsToFivePointScale() {
        assertEquals(5, ComprehendRatingClient.toRating("POSITIVE", s(0.95, 0.01), "FDA").score());
        assertEquals(4, ComprehendRatingClient.toRating("POSITIVE", s(0.55, 0.10), "CONTRACT").score());
        assertEquals(3, ComprehendRatingClient.toRating("NEUTRAL", s(0.10, 0.05), "OTHER").score());
        assertEquals(3, ComprehendRatingClient.toRating("MIXED", s(0.45, 0.40), "OTHER").score());
        assertEquals(2, ComprehendRatingClient.toRating("NEGATIVE", s(0.10, 0.45), "OTHER").score());
        assertEquals(1, ComprehendRatingClient.toRating("NEGATIVE", s(0.02, 0.90), "OTHER").score());
    }

    @Test
    void dilutionIsNeverRatedPositive() {
        AiRating r = ComprehendRatingClient.toRating("POSITIVE", s(0.90, 0.01), "OFFERING_DILUTION");
        assertEquals(2, r.score());
        assertTrue(r.summary().contains("capped"), r.summary());
        assertEquals(1, ComprehendRatingClient.toRating("NEGATIVE", s(0.0, 0.9), "OFFERING_DILUTION").score());
    }

    @Test
    void keywordCatalysts() {
        assertEquals("OFFERING_DILUTION", CatalystKeywords.detect("Acme Announces Pricing of $5 Million Registered Direct Offering"));
        assertEquals("OFFERING_DILUTION", CatalystKeywords.detect("Acme enters into at-the-market sales agreement"));
        assertEquals("REVERSE_SPLIT", CatalystKeywords.detect("Acme announces 1-for-20 reverse stock split"));
        assertEquals("DELISTING", CatalystKeywords.detect("Acme receives Nasdaq notice regarding minimum bid price"));
        assertEquals("FDA", CatalystKeywords.detect("FDA grants Fast Track designation to ACM-101"));
        assertEquals("CLINICAL_TRIAL", CatalystKeywords.detect("Positive topline results from Phase 2 study"));
        assertEquals("MERGER_ACQUISITION", CatalystKeywords.detect("Acme to be acquired by Globex for $12 per share"));
        assertEquals("EARNINGS", CatalystKeywords.detect("Acme reports third quarter 2026 financial results"));
        assertEquals("CONTRACT", CatalystKeywords.detect("Acme awarded $40 million Department of Defense contract"));
        assertEquals("OTHER", CatalystKeywords.detect("Acme to present at investor conference"));
        assertFalse(CatalystKeywords.detect("Acme said demand was strong").equals("CRYPTO_AI_THEME"));
    }

    @Test
    void textIsCutToTheByteLimitOnACharacterBoundary() {
        String body = "Ä€😀".repeat(3000); // 2 + 3 + 4 bytes per repeat
        NewsItem n = new NewsItem(1L, "x", "x", "NEWS", "Headline", "u", null, body, ",A,", Instant.now(), null);
        String t = ComprehendRatingClient.text(n);
        assertTrue(t.getBytes(StandardCharsets.UTF_8).length <= ComprehendRatingClient.MAX_BYTES);
        assertFalse(Character.isHighSurrogate(t.charAt(t.length() - 1)));
        assertTrue(t.startsWith("Headline\n"));
    }

    static AiSettingsStore.ConnectionUpdate aws(String provider, String secret, String keyId, String region) {
        return new AiSettingsStore.ConnectionUpdate(provider, null, secret, null, keyId, region, true, null, null);
    }

    @Test
    void comprehendSettingsValidation() {
        assertTrue(AiSettingsStore.validate(aws("comprehend", "secret", "AKIAIOSFODNN7EXAMPLE", "eu-central-1"), null).isEmpty());
        assertFalse(AiSettingsStore.validate(aws("aws", "secret", null, "eu-central-1"), null).isEmpty());
        assertFalse(AiSettingsStore.validate(aws("comprehend", "secret", "AKIAIOSFODNN7EXAMPLE", "mars-north-1"), null).isEmpty());
        assertFalse(AiSettingsStore.validate(aws("comprehend", null, "AKIAIOSFODNN7EXAMPLE", null), null).isEmpty());
    }
}
