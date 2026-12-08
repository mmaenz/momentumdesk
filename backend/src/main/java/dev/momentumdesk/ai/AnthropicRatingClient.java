package dev.momentumdesk.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.models.ModelInfo;
import com.anthropic.models.models.ModelListPage;
import com.anthropic.models.models.ModelListParams;
import io.micronaut.context.annotation.Value;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Claude via the official Anthropic Java SDK: structured JSON output, low effort (rating is a classification task),
 * and server-side refusal fallbacks ("default") on models that support them.
 */
@Singleton
public class AnthropicRatingClient implements RatingClient {
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private final Map<String, AnthropicClient> clients = new ConcurrentHashMap<>();
    private final String baseUrl;

    public AnthropicRatingClient(@Value("${app.ai.anthropic-base-url:}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    @Override
    public boolean supports(AiProvider provider) {
        return provider == AiProvider.ANTHROPIC;
    }

    /** Server-side fallbacks exist for Opus 5.x and Fable; other models (e.g. Haiku 5.5) reject the parameter. */
    static boolean supportsFallbacks(String model) {
        return model.startsWith("claude-opus-5") || model.startsWith("claude-fable-5");
    }

    private AnthropicClient client(String apiKey) {
        return clients.computeIfAbsent(apiKey, k -> {
            AnthropicOkHttpClient.Builder b = AnthropicOkHttpClient.builder().apiKey(k)
                    .timeout(Duration.ofSeconds(90)).maxRetries(2);
            if (!baseUrl.isBlank()) b.baseUrl(baseUrl);
            return b.build();
        });
    }

    @Override
    public String complete(Config c, String system, String user) {
        if (c.apiKey() == null || c.apiKey().isBlank()) throw new AiException(AiException.Kind.CONFIG, "no Anthropic API key");
        BetaJsonOutputFormat.Schema.Builder schema = BetaJsonOutputFormat.Schema.builder();
        RatingPrompt.schema().forEach((k, v) -> schema.putAdditionalProperty(k, JsonValue.from(v)));
        MessageCreateParams.Builder p = MessageCreateParams.builder()
                .model(c.model())
                .maxTokens(4000L)
                .system(system)
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.LOW)
                        .format(BetaJsonOutputFormat.builder().schema(schema.build()).build())
                        .build())
                .addUserMessage(user);
        if (supportsFallbacks(c.model())) p.addBeta(FALLBACK_BETA).fallbacksDefault();
        BetaMessage msg;
        try {
            msg = client(c.apiKey()).beta().messages().create(p.build());
        } catch (AnthropicServiceException e) {
            throw AiException.forStatus(e.statusCode(), "Anthropic", e.getMessage());
        } catch (AnthropicIoException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, "Anthropic API not reachable: " + e.getMessage(), e);
        }
        if (msg.stopReason().map(BetaStopReason.REFUSAL::equals).orElse(false)) {
            throw new AiException(AiException.Kind.REFUSED, "Claude declined to rate this item");
        }
        if (msg.stopReason().map(BetaStopReason.MAX_TOKENS::equals).orElse(false)) {
            throw new AiException(AiException.Kind.BAD_ANSWER, "answer was cut off (max_tokens)");
        }
        return msg.content().stream().flatMap(b -> b.text().stream()).map(t -> t.text()).collect(Collectors.joining());
    }

    /** Models API (newest first, as returned). */
    @Override
    public List<ModelOption> listModels(Config c) {
        if (c.apiKey() == null || c.apiKey().isBlank()) throw new AiException(AiException.Kind.CONFIG, "no Anthropic API key");
        List<ModelOption> out = new ArrayList<>();
        try {
            ModelListPage page = client(c.apiKey()).models().list(ModelListParams.builder().limit(100L).build());
            for (int pages = 0; ; pages++) {
                for (ModelInfo m : page.items()) out.add(new ModelOption(m.id(), m.displayName()));
                if (!page.hasNextPage() || pages >= 5) break;
                page = page.nextPage();
            }
        } catch (AnthropicServiceException e) {
            throw AiException.forStatus(e.statusCode(), "Anthropic", e.getMessage());
        } catch (AnthropicIoException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, "Anthropic API not reachable: " + e.getMessage(), e);
        }
        return out;
    }

    @PreDestroy
    void close() {
        clients.values().forEach(AnthropicClient::close);
    }
}
