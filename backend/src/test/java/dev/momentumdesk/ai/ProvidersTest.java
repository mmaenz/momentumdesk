package dev.momentumdesk.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProvidersTest {

    @Test
    void newProvidersParse() {
        assertEquals(AiProvider.GROK, AiProvider.parse("xai"));
        assertEquals(AiProvider.HUGGINGFACE, AiProvider.parse("hf"));
        assertEquals(AiProvider.QWEN, AiProvider.parse("alibaba"));
        assertTrue(AiProvider.GROK.hasBillingApi());
        assertTrue(AiProvider.ANTHROPIC.hasBillingApi());
        assertFalse(AiProvider.QWEN.hasBillingApi());
    }

    @Test
    void creditErrorsOfNewProviders() {
        AiException hf = AiException.forStatus(402, "Hugging Face",
                "{\"error\":\"You have exceeded your monthly included credits for Inference Providers.\"}");
        assertEquals(AiException.Kind.QUOTA, hf.kind);
        AiException qwen = AiException.forStatus(403, "Qwen",
                "{\"error\":{\"code\":\"AllocationQuota.FreeTierOnly\",\"message\":\"The free tier of the model has been exhausted.\"}}");
        assertEquals(AiException.Kind.QUOTA, qwen.kind);
        AiException grok = AiException.forStatus(403, "Grok",
                "{\"error\":\"Your newly created team doesn't have any credits yet.\"}");
        assertEquals(AiException.Kind.QUOTA, grok.kind);
        assertEquals(AiException.Kind.AUTH, AiException.forStatus(403, "Qwen", "{\"code\":\"InvalidApiKey\"}").kind);
    }

    @Test
    void modelFilters() {
        assertTrue(OpenAiRatingClient.isGrokTextModel("grok-4.3"));
        assertFalse(OpenAiRatingClient.isGrokTextModel("grok-imagine-image"));
        assertFalse(OpenAiRatingClient.isGrokTextModel("grok-voice-3.0"));
        assertTrue(OpenAiRatingClient.isQwenTextModel("qwen-plus"));
        assertTrue(OpenAiRatingClient.isQwenTextModel("qwen3-max"));
        assertFalse(OpenAiRatingClient.isQwenTextModel("qwen-vl-max"));
        assertFalse(OpenAiRatingClient.isQwenTextModel("text-embedding-v4"));
    }

    @Test
    void thinkingBeforeTheAnswerIsIgnored() {
        var json = io.micronaut.json.JsonMapper.createDefault();
        AiRating r = RatingPrompt.parse(json, "<think>maybe {x} or {y}?</think>\n{\"score\":4,\"catalyst\":\"EARNINGS\",\"summary\":\"Beat.\"}");
        assertEquals(4, r.score());
        assertEquals("EARNINGS", r.catalyst());
    }
}
