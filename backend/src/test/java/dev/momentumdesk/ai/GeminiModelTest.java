package dev.momentumdesk.ai;

import dev.momentumdesk.common.Json;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class GeminiModelTest {

    @Test
    void autoPicksNewestStableFlash() throws Exception {
        String list = """
                {"models":[
                 {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-3.5-flash","supportedGenerationMethods":["generateContent","countTokens"]},
                 {"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-4.0-flash-preview-09-2027","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/gemini-4.0-pro","supportedGenerationMethods":["generateContent"]},
                 {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
                 {"name":"models/gemini-9-flash","supportedGenerationMethods":["embedContent"]}
                ]}""";
        var models = Json.items(JsonMapper.createDefault().readValue(list, JsonNode.class), "models");
        assertEquals(Optional.of("gemini-3.5-flash-lite"), GeminiRatingClient.pick(models));
    }

    @Test
    void nothingSuitable() throws Exception {
        String list = """
                {"models":[{"name":"models/gemini-4.0-pro","supportedGenerationMethods":["generateContent"]}]}""";
        var models = Json.items(JsonMapper.createDefault().readValue(list, JsonNode.class), "models");
        assertTrue(GeminiRatingClient.pick(models).isEmpty());
    }

    @Test
    void autoValues() {
        assertTrue(GeminiRatingClient.isAuto("auto"));
        assertTrue(GeminiRatingClient.isAuto(" AUTO "));
        assertTrue(GeminiRatingClient.isAuto(null));
        assertFalse(GeminiRatingClient.isAuto("gemini-3.5-flash"));
        assertEquals(GeminiRatingClient.AUTO, AiProvider.GEMINI.defaultModel);
    }
}
