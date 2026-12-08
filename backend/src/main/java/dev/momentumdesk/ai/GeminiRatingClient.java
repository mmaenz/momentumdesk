package dev.momentumdesk.ai;

import dev.momentumdesk.common.Json;
import io.micronaut.json.tree.JsonNode;
import jakarta.inject.Singleton;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Google Gemini API (generateContent) with a JSON response schema.
 * The API has no "default model": every request names one. With model {@value #AUTO} the client lists the models
 * the key may use and takes the newest stable Flash model (Flash-Lite preferred at equal version), so Google retiring
 * a model doesn't break rating.
 */
@Singleton
public class GeminiRatingClient implements RatingClient {
    static final String URL = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    static final String MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000";
    public static final String AUTO = "auto";
    /** stable names only: gemini-3.5-flash, gemini-3.5-flash-lite (no -preview, -exp or dated variants) */
    private static final Pattern STABLE_FLASH = Pattern.compile("models/(gemini-(\\d+(?:\\.\\d+)?)-flash(-lite)?)");
    private static final Duration RESOLVE_TTL = Duration.ofHours(12);

    private record Resolved(String model, Instant at) {}

    /** per API key (hashed), since keys can differ in which models they may use */
    private final Map<String, Resolved> resolved = new ConcurrentHashMap<>();
    private final AiHttp http;

    public GeminiRatingClient(AiHttp http) {
        this.http = http;
    }

    @Override
    public boolean supports(AiProvider provider) {
        return provider == AiProvider.GEMINI;
    }

    /** Gemini's responseSchema is an OpenAPI subset: no additionalProperties, enums only on strings. */
    static Map<String, Object> schema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("score", Map.of("type", "integer", "description", "1 very negative, 2 negative, 3 neutral, 4 positive, 5 very positive"));
        props.put("catalyst", Map.of("type", "string", "enum", RatingPrompt.CATALYSTS));
        props.put("summary", Map.of("type", "string"));
        return Map.of("type", "object", "properties", props, "required", List.of("score", "catalyst", "summary"),
                "propertyOrdering", List.of("score", "catalyst", "summary"));
    }

    static boolean isAuto(String model) {
        return model == null || model.isBlank() || AUTO.equalsIgnoreCase(model.strip());
    }

    @Override
    public String modelName(Config c) {
        if (!isAuto(c.model())) return c.model();
        Resolved r = c.apiKey() == null ? null : resolved.get(keyHash(c.apiKey()));
        return r == null ? AUTO : r.model();
    }

    /** Newest stable Flash model that supports generateContent; Flash-Lite wins at the same version. */
    static Optional<String> pick(List<JsonNode> models) {
        record Candidate(String name, double version, boolean lite) {}
        return models.stream()
                .filter(m -> Json.items(m, "supportedGenerationMethods").stream().anyMatch(x -> "generateContent".equals(x.coerceStringValue())))
                .map(m -> {
                    Matcher x = STABLE_FLASH.matcher(String.valueOf(Json.text(m, "name")));
                    return x.matches() ? new Candidate(x.group(1), Double.parseDouble(x.group(2)), x.group(3) != null) : null;
                })
                .filter(java.util.Objects::nonNull)
                .max(Comparator.comparingDouble(Candidate::version).thenComparing(Candidate::lite))
                .map(Candidate::name);
    }

    /** Gemini text models for generateContent (no embedding, image, speech or live models), newest version first. */
    static List<ModelOption> chatModels(List<JsonNode> models) {
        Pattern version = Pattern.compile("gemini-(\\d+(?:\\.\\d+)?)");
        return models.stream()
                .filter(m -> Json.items(m, "supportedGenerationMethods").stream().anyMatch(x -> "generateContent".equals(x.coerceStringValue())))
                .filter(m -> {
                    String n = String.valueOf(Json.text(m, "name"));
                    return n.startsWith("models/gemini-") && !n.matches(".*(embedding|image|tts|live|audio|vision|aqa|robotics|computer-use).*");
                })
                .sorted(java.util.Comparator.comparingDouble((JsonNode m) -> {
                    Matcher x = version.matcher(String.valueOf(Json.text(m, "name")));
                    return x.find() ? -Double.parseDouble(x.group(1)) : 0;
                }).thenComparing(m -> String.valueOf(Json.text(m, "name"))))
                .map(m -> {
                    String id = Json.text(m, "name").substring("models/".length());
                    String label = Json.text(m, "displayName");
                    return new ModelOption(id, label == null || label.isBlank() ? id : label);
                })
                .toList();
    }

    @Override
    public List<ModelOption> listModels(Config c) {
        if (c.apiKey() == null || c.apiKey().isBlank()) throw new AiException(AiException.Kind.CONFIG, "no Gemini API key");
        List<JsonNode> models = Json.items(http.get("Gemini", MODELS_URL, Map.of("x-goog-api-key", c.apiKey()), 30), "models");
        List<ModelOption> out = new java.util.ArrayList<>();
        String auto = pick(models).orElse(null);
        out.add(new ModelOption(AUTO, "Automatic" + (auto == null ? "" : " (now " + auto + ")")));
        out.addAll(chatModels(models));
        return out;
    }

    private String resolve(String apiKey, boolean refresh) {
        String k = keyHash(apiKey);
        Resolved r = resolved.get(k);
        if (!refresh && r != null && r.at().plus(RESOLVE_TTL).isAfter(Instant.now())) return r.model();
        JsonNode res = http.get("Gemini", MODELS_URL, Map.of("x-goog-api-key", apiKey), 30);
        String model = pick(Json.items(res, "models")).orElseThrow(() -> new AiException(AiException.Kind.CONFIG,
                "no stable Gemini Flash model available for this key: enter a model name in your AI settings"));
        resolved.put(k, new Resolved(model, Instant.now()));
        return model;
    }

    private static String keyHash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String complete(Config c, String system, String user) {
        if (c.apiKey() == null || c.apiKey().isBlank()) throw new AiException(AiException.Kind.CONFIG, "no Gemini API key");
        if (!isAuto(c.model())) return generate(c.model(), c.apiKey(), system, user);
        try {
            return generate(resolve(c.apiKey(), false), c.apiKey(), system, user);
        } catch (AiException e) {
            // the chosen model was retired in the meantime: choose again once
            if (e.kind != AiException.Kind.CONFIG) throw e;
            return generate(resolve(c.apiKey(), true), c.apiKey(), system, user);
        }
    }

    private String generate(String model, String apiKey, String system, String user) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", system))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", user)))));
        body.put("generationConfig", Map.of("responseMimeType", "application/json", "responseSchema", schema(),
                "temperature", 0));
        JsonNode res = http.post("Gemini", String.format(URL, URLEncoder.encode(model, StandardCharsets.UTF_8)),
                Map.of("x-goog-api-key", apiKey), body, 90);
        String blocked = Json.text(Json.at(res, "promptFeedback"), "blockReason");
        if (blocked != null) throw new AiException(AiException.Kind.REFUSED, "Gemini blocked the item: " + blocked);
        List<JsonNode> candidates = Json.items(res, "candidates");
        if (candidates.isEmpty()) throw new AiException(AiException.Kind.BAD_ANSWER, "Gemini returned no candidates");
        JsonNode cand = candidates.get(0);
        String finish = Json.text(cand, "finishReason");
        if ("SAFETY".equals(finish) || "PROHIBITED_CONTENT".equals(finish)) throw new AiException(AiException.Kind.REFUSED, "Gemini declined (" + finish + ")");
        if ("MAX_TOKENS".equals(finish)) throw new AiException(AiException.Kind.BAD_ANSWER, "answer was cut off");
        return Json.items(Json.at(cand, "content"), "parts").stream().map(p -> Json.text(p, "text"))
                .filter(t -> t != null).collect(Collectors.joining());
    }
}
