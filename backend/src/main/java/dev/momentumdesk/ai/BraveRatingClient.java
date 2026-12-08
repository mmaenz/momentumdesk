package dev.momentumdesk.ai;

import dev.momentumdesk.common.Json;
import io.micronaut.context.annotation.Value;
import io.micronaut.json.tree.JsonNode;
import jakarta.inject.Singleton;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Brave Answers API (https://api.search.brave.com/res/v1/chat/completions, OpenAI-compatible): the AI behind Brave
 * Search, grounded in a live web search. It accepts exactly one user message (system prompts are rejected with 422)
 * and no JSON schema, so instructions, the item and the answer format go into that message and the answer is parsed
 * leniently. Each request runs a billed web search (Answers plan).
 */
@Singleton
public class BraveRatingClient implements RatingClient {
    static final String BASE = "https://api.search.brave.com";
    private final String url;
    /** the instructions and the item go into one query; keep it compact */
    static final int MAX_MESSAGE = 6000;
    private final AiHttp http;

    public BraveRatingClient(AiHttp http, @Value("${app.ai.brave-base-url:}") String baseUrl) {
        this.http = http;
        this.url = (baseUrl == null || baseUrl.isBlank() ? BASE : baseUrl.replaceAll("/+$", "")) + "/res/v1/chat/completions";
    }

    @Override
    public boolean supports(AiProvider provider) {
        return provider == AiProvider.BRAVE;
    }

    static String message(String system, String user) {
        String text = system.strip() + "\n\n" + RatingPrompt.JSON_ONLY + "\n\n" + user.strip();
        return text.length() > MAX_MESSAGE ? text.substring(0, MAX_MESSAGE) + "\n</item>" : text;
    }

    @Override
    public String complete(Config c, String system, String user) {
        if (c.apiKey() == null || c.apiKey().isBlank()) throw new AiException(AiException.Kind.CONFIG, "no Brave API key");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", c.model());
        // Brave streams by default; citations, entities and research mode would require streaming
        body.put("stream", false);
        body.put("country", "us");
        body.put("language", "en");
        body.put("messages", List.of(Map.of("role", "user", "content", message(system, user))));
        JsonNode res = http.post("Brave", url, Map.of("x-subscription-token", c.apiKey()), body, 90);
        List<JsonNode> choices = Json.items(res, "choices");
        if (choices.isEmpty()) throw new AiException(AiException.Kind.BAD_ANSWER, "Brave returned no answer");
        String text = Json.text(Json.at(choices.get(0), "message"), "content");
        if (text == null || text.isBlank()) throw new AiException(AiException.Kind.BAD_ANSWER, "Brave returned an empty answer");
        // drop any inline tags (citations/usage) before the lenient JSON parse
        return text.replaceAll("(?s)<(citation|usage|progress)>.*?</\\1>", "");
    }
}
