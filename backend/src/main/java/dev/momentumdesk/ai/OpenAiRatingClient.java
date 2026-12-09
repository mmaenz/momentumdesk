package dev.momentumdesk.ai;

import dev.momentumdesk.common.Json;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import jakarta.inject.Singleton;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI Chat Completions, also used for local OpenAI-compatible servers (Ollama, LM Studio, llama.cpp, vLLM).
 * OpenAI gets a strict JSON schema; local servers get JSON mode instructions only, since schema support varies.
 */
@Singleton
public class OpenAiRatingClient implements RatingClient {
    static final String OPENAI_URL = "https://api.openai.com/v1";
    static final String XAI_URL = "https://api.x.ai/v1";
    static final String HF_URL = "https://router.huggingface.co/v1";
    static final String OPENROUTER_URL = "https://openrouter.ai/api/v1";
    /** Alibaba Cloud Model Studio, international (Singapore): the region with the free quota for new users */
    static final String QWEN_URL = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1";
    private final AiHttp http;
    private final JsonMapper json;
    private final String openAiBase;
    private final String xaiBase;
    private final String hfBase;
    private final String qwenBase;
    private final String openRouterBase;

    public OpenAiRatingClient(AiHttp http, JsonMapper json,
                              @io.micronaut.context.annotation.Value("${app.ai.openai-base-url:}") String openAiBase,
                              @io.micronaut.context.annotation.Value("${app.ai.xai-base-url:}") String xaiBase,
                              @io.micronaut.context.annotation.Value("${app.ai.huggingface-base-url:}") String hfBase,
                              @io.micronaut.context.annotation.Value("${app.ai.qwen-base-url:}") String qwenBase,
                              @io.micronaut.context.annotation.Value("${app.ai.openrouter-base-url:}") String openRouterBase) {
        this.http = http;
        this.json = json;
        this.openAiBase = or(openAiBase, OPENAI_URL);
        this.xaiBase = or(xaiBase, XAI_URL);
        this.hfBase = or(hfBase, HF_URL);
        this.qwenBase = or(qwenBase, QWEN_URL);
        this.openRouterBase = or(openRouterBase, OPENROUTER_URL);
    }

    private static String or(String configured, String fallback) {
        return configured == null || configured.isBlank() ? fallback : configured.replaceAll("/+$", "");
    }

    /** JSON schema output is guaranteed by OpenAI and xAI; the others get JSON mode or only the instruction. */
    private static boolean strictSchema(Config c) {
        return c.provider() == AiProvider.OPENAI || c.provider() == AiProvider.GROK;
    }

    /** OpenAI and xAI speak the same chat completions API with JSON-schema output; LOCAL is any compatible server. */
    private String base(Config c) {
        return switch (c.provider()) {
            case LOCAL -> c.baseUrl() == null || c.baseUrl().isBlank() ? AiProvider.DEFAULT_LOCAL_URL : c.baseUrl();
            case GROK -> xaiBase;
            case HUGGINGFACE -> hfBase;
            case QWEN -> qwenBase;
            case OPENROUTER -> openRouterBase;
            default -> openAiBase;
        };
    }

    private static String name(Config c) {
        return switch (c.provider()) {
            case LOCAL -> "Local AI";
            case GROK -> "Grok";
            case HUGGINGFACE -> "Hugging Face";
            case QWEN -> "Qwen";
            case OPENROUTER -> "OpenRouter";
            default -> "OpenAI";
        };
    }

    /** Qwen chat models (no image, audio, embedding or OCR models). */
    static boolean isQwenTextModel(String id) {
        String m = id.toLowerCase(java.util.Locale.ROOT);
        return (m.startsWith("qwen") || m.startsWith("qwq")) && !m.matches(".*(vl|image|audio|omni|tts|asr|embed|ocr|mt-|coder|realtime|livetranslate).*");
    }

    /**
     * OpenRouter models that answer text through chat completions: no image / audio output, no batch-only variants.
     */
    static boolean isOpenRouterTextModel(JsonNode m) {
        String id = Json.text(m, "id");
        if (id == null || id.endsWith(":batch")) return false;
        List<String> out = Json.items(Json.at(m, "architecture"), "output_modalities").stream().map(JsonNode::coerceStringValue).toList();
        if (!out.isEmpty() && !out.equals(List.of("text"))) return false;
        List<String> endpoints = Json.items(m, "endpoints").stream().map(JsonNode::coerceStringValue).toList();
        return endpoints.isEmpty() || endpoints.contains("/api/v1/chat/completions");
    }

    /** Grok text models (no image, video or voice models). */
    static boolean isGrokTextModel(String id) {
        String m = id.toLowerCase(java.util.Locale.ROOT);
        return m.startsWith("grok-") && !m.matches(".*(imagine|image|video|voice|vision|embed).*");
    }

    @Override
    public boolean supports(AiProvider provider) {
        return provider == AiProvider.OPENAI || provider == AiProvider.GROK || provider == AiProvider.HUGGINGFACE
                || provider == AiProvider.QWEN || provider == AiProvider.OPENROUTER || provider == AiProvider.LOCAL;
    }

    /** Text models that can rate (chat completions); the list also contains audio, image, embedding, … models. */
    static boolean isChatModel(String id) {
        String m = id.toLowerCase(java.util.Locale.ROOT);
        if (!(m.startsWith("gpt-") || m.startsWith("chatgpt-") || m.matches("o\\d.*"))) return false;
        for (String no : List.of("audio", "realtime", "tts", "transcribe", "image", "embedding", "search", "instruct", "codex", "computer-use", "moderation")) {
            if (m.contains(no)) return false;
        }
        return true;
    }

    /** GET /v1/models, chat models only, newest first. */
    @Override
    public List<ModelOption> listModels(Config c) {
        if (c.provider() == AiProvider.LOCAL) return RatingClient.super.listModels(c);
        if (c.apiKey() == null || c.apiKey().isBlank()) throw new AiException(AiException.Kind.CONFIG, "no " + name(c) + " API key");
        AiProvider p = c.provider();
        JsonNode res;
        try {
            res = http.get(name(c), base(c) + "/models", Map.of("Authorization", "Bearer " + c.apiKey()), 30);
        } catch (AiException e) {
            // Model Studio may not list models on every endpoint: offer the suggestions, unless the key is wrong
            if (p == AiProvider.QWEN && e.kind != AiException.Kind.AUTH) return RatingClient.super.listModels(c);
            throw e;
        }
        return Json.items(res, "data").stream()
                .filter(m -> Json.text(m, "id") != null && switch (p) {
                    case OPENROUTER -> isOpenRouterTextModel(m);
                    case GROK -> isGrokTextModel(Json.text(m, "id"));
                    case OPENAI -> isChatModel(Json.text(m, "id"));
                    case QWEN -> isQwenTextModel(Json.text(m, "id"));
                    default -> true;
                })
                .sorted(java.util.Comparator.comparingLong((JsonNode m) -> Json.lng(m, "created")).reversed())
                .map(m -> new ModelOption(Json.text(m, "id"), Json.text(m, "id")))
                .toList();
    }

    @Override
    public String complete(Config c, String system, String user) {
        boolean local = c.provider() == AiProvider.LOCAL;
        boolean strict = strictSchema(c);
        String base = base(c);
        String name = name(c);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", c.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content", strict ? system : system + "\n\n" + RatingPrompt.JSON_ONLY),
                Map.of("role", "user", "content", user)));
        if (c.provider() == AiProvider.OPENROUTER) {
            // forwarded to models with structured outputs, silently dropped for the others (they follow the instruction)
            body.put("response_format", Map.of("type", "json_schema",
                    "json_schema", Map.of("name", "news_rating", "strict", true, "schema", RatingPrompt.schema())));
        } else if (local || c.provider() == AiProvider.HUGGINGFACE) {
            body.put("temperature", 0);
            body.put("stream", false);
        } else if (c.provider() == AiProvider.QWEN) {
            body.put("response_format", Map.of("type", "json_object"));
            body.put("enable_thinking", false); // Qwen3 hybrid models: a plain answer, no streaming needed
        } else {
            body.put("response_format", Map.of("type", "json_schema",
                    "json_schema", Map.of("name", "news_rating", "strict", true, "schema", RatingPrompt.schema())));
        }
        Map<String, String> headers = new HashMap<>();
        if (c.apiKey() != null && !c.apiKey().isBlank()) headers.put("Authorization", "Bearer " + c.apiKey());
        if (c.provider() == AiProvider.OPENROUTER) headers.put("X-Title", "MomentumDesk"); // app name in OpenRouter's activity log
        JsonNode res = http.post(name, base.replaceAll("/+$", "") + "/chat/completions", headers, body, local ? 180 : 90);
        List<JsonNode> choices = Json.items(res, "choices");
        if (choices.isEmpty()) throw new AiException(AiException.Kind.BAD_ANSWER, name + " returned no choices");
        JsonNode first = choices.get(0);
        JsonNode message = Json.at(first, "message");
        String refusal = Json.text(message, "refusal");
        if (refusal != null && !refusal.isBlank()) throw new AiException(AiException.Kind.REFUSED, name + " declined: " + refusal);
        if ("length".equals(Json.text(first, "finish_reason"))) throw new AiException(AiException.Kind.BAD_ANSWER, "answer was cut off");
        return Json.text(message, "content");
    }
}
