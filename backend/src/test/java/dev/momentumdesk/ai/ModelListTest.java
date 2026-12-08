package dev.momentumdesk.ai;

import dev.momentumdesk.common.Json;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModelListTest {

    @Test
    void openAiKeepsOnlyChatModels() {
        for (String ok : List.of("gpt-5-mini", "gpt-5", "gpt-4.1-mini", "o4-mini", "chatgpt-4o-latest")) {
            assertTrue(OpenAiRatingClient.isChatModel(ok), ok);
        }
        for (String no : List.of("text-embedding-3-large", "whisper-1", "dall-e-3", "gpt-4o-realtime-preview", "tts-1",
                "gpt-4o-mini-transcribe", "gpt-image-1", "omni-moderation-latest", "gpt-4o-search-preview", "davinci-002")) {
            assertFalse(OpenAiRatingClient.isChatModel(no), no);
        }
    }

    @Test
    void geminiTextModelsNewestFirst() throws Exception {
        String list = """
                {"models":[
                 {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-3.5-flash-lite","displayName":"Gemini 3.5 Flash-Lite","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-3.5-pro","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]},
                 {"name":"models/gemini-3.5-flash-image","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-2.5-flash-preview-tts","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemma-3-12b-it","supportedGenerationMethods":["generateContent"]}
                ]}""";
        var models = Json.items(JsonMapper.createDefault().readValue(list, JsonNode.class), "models");
        var out = GeminiRatingClient.chatModels(models);
        assertEquals(List.of("gemini-3.5-flash-lite", "gemini-3.5-pro", "gemini-2.5-flash"),
                out.stream().map(RatingClient.ModelOption::id).toList());
        assertEquals("Gemini 3.5 Flash-Lite", out.get(0).label());
        assertEquals("gemini-3.5-pro", out.get(1).label(), "no display name: the id");
    }

    @Test
    void fixedChoiceForBrave() {
        var cfg = new RatingClient.Config(AiProvider.BRAVE, "brave", "k", null, null, null);
        RatingClient brave = new RatingClient() {
            public boolean supports(AiProvider p) { return true; }
            public String complete(Config c, String s, String u) { return ""; }
        };
        assertEquals(List.of("brave", "brave-pro"), brave.listModels(cfg).stream().map(RatingClient.ModelOption::id).toList());
    }
}
