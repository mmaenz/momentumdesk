package dev.momentumdesk.ai;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class UsageTest {

    private static Optional<QuotaHeaders.Window> parse(Map<String, String> h) {
        return QuotaHeaders.parse(n -> Optional.ofNullable(h.get(n)));
    }

    @Test
    void braveMonthlyQuotaFromHeaders() {
        var w = parse(Map.of("x-ratelimit-policy", "1;w=1, 15000;w=2592000", "x-ratelimit-limit", "1, 15000",
                "x-ratelimit-remaining", "0, 2400", "x-ratelimit-reset", "1, 1419704")).orElseThrow();
        assertEquals(15000, w.limit());
        assertEquals(2400, w.remaining());
        assertEquals(2592000, w.windowSeconds());
        assertEquals(0.84, w.used(), 1e-9);
        assertEquals("this month", AiUsageTracker.windowName(w.windowSeconds()));
        // only a per-second window: nothing to track
        assertTrue(parse(Map.of("x-ratelimit-limit", "1", "x-ratelimit-remaining", "0", "x-ratelimit-reset", "1")).isEmpty());
        assertTrue(parse(Map.of()).isEmpty());
    }

    @Test
    void zeroLimitIsNoQuotaNotUsedUp() {
        // Brave on 2026-12-04, sent with a successful answer: "0 of 0 this month" took the service out for the month
        assertTrue(parse(Map.of("x-ratelimit-policy", "1;w=1, 0;w=2678400", "x-ratelimit-limit", "1, 0",
                "x-ratelimit-remaining", "0, 0", "x-ratelimit-reset", "1, 2332835")).isEmpty());
    }

    @Test
    void quotaErrorsAreRecognised() {
        String gemini = """
                {"error":{"code":429,"status":"RESOURCE_EXHAUSTED","details":[{"@type":"type.googleapis.com/google.rpc.QuotaFailure",
                "violations":[{"quotaMetric":"generativelanguage.googleapis.com/generate_content_free_tier_requests",
                "quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"250"}]}]}}""";
        AiException e = AiException.forStatus(429, "Gemini", gemini);
        assertEquals(AiException.Kind.QUOTA, e.kind);
        assertEquals(250, e.dailyLimit);
        assertNotNull(e.until);
        assertEquals(AiException.Kind.RATE_LIMIT, AiException.forStatus(429, "Gemini", "{\"quotaId\":\"GenerateRequestsPerMinutePerProjectPerModel-FreeTier\"}").kind);
        assertEquals(AiException.Kind.QUOTA, AiException.forStatus(429, "OpenAI", "{\"error\":{\"code\":\"insufficient_quota\"}}").kind);
        // busy, not broken: retried within seconds instead of pausing the service (Gemini free tier, Anthropic 529)
        assertEquals(AiException.Kind.OVERLOADED, AiException.forStatus(503, "Gemini",
                "{\"error\":{\"code\":503,\"message\":\"This model is currently experiencing high demand.\",\"status\":\"UNAVAILABLE\"}}").kind);
        assertEquals(AiException.Kind.OVERLOADED, AiException.forStatus(529, "Anthropic", "{\"type\":\"overloaded_error\"}").kind);
        assertEquals(AiException.Kind.UNAVAILABLE, AiException.forStatus(500, "Gemini", "").kind);
        assertEquals(AiException.Kind.QUOTA, AiException.forStatus(400, "Anthropic", "Your credit balance is too low to access the Anthropic API.").kind);
        assertEquals(AiException.Kind.QUOTA, AiException.forStatus(402, "Brave", "").kind);
        assertEquals(AiException.Kind.AUTH, AiException.forStatus(401, "OpenAI", "bad key").kind);
    }

    private static AiConnection conn(long id) {
        return new AiConnection(id, 1L, "GEMINI", null, "enc", null, null, null, null, true, (int) id, null, "DAY", null, null, null, null, null, null, null, true);
    }

    @Test
    void weightsFollowUsage() {
        assertEquals(1.0, new AiUsageTracker.Usage(null, "OK", null, null).weight());
        assertEquals(0.5, new AiUsageTracker.Usage(50, "OK", null, null).weight(), 1e-9);
        assertEquals(0.05, new AiUsageTracker.Usage(90, "HIGH", null, null).weight(), 1e-9);
        assertEquals(0.0, new AiUsageTracker.Usage(100, "EXHAUSTED", null, null).weight());
    }

    @Test
    void weightedRotationSpreadsByWeight() {
        List<AiConnection> free = List.of(conn(1), conn(2), conn(3));
        Map<Long, Double> weights = Map.of(1L, 1.0, 2L, 1.0, 3L, 0.1); // 3 is at 90 %
        Map<Long, Double> state = new HashMap<>();
        Map<Long, Integer> count = new HashMap<>();
        for (int i = 0; i < 210; i++) {
            List<AiConnection> order = AiUsageTracker.pick(free, weights, state);
            assertEquals(3, order.size(), "others stay as fallbacks");
            count.merge(order.get(0).id(), 1, Integer::sum);
        }
        assertEquals(100, count.get(1L));
        assertEquals(100, count.get(2L));
        assertEquals(10, count.get(3L));
        // equal weights: strict turns 1, 2, 3, 1, …
        Map<Long, Double> s2 = new HashMap<>();
        List<Long> seq = new ArrayList<>();
        for (int i = 0; i < 6; i++) seq.add(AiUsageTracker.pick(free, Map.of(1L, 1.0, 2L, 1.0, 3L, 1.0), s2).get(0).id());
        assertEquals(List.of(1L, 2L, 3L, 1L, 2L, 3L), seq);
    }

    @Test
    void ownLimitIsMarked() {
        assertFalse(new AiUsageTracker.Usage(100, "EXHAUSTED", "quota", null).ownLimit());
        assertTrue(new AiUsageTracker.Usage(100, "EXHAUSTED", "31 / 31 today (your limit)", null, true).ownLimit());
    }
}
