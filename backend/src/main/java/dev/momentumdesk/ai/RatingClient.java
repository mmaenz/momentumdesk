package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/** One AI provider. */
public interface RatingClient {
    /** keyId / region: AWS access key ID and region (Comprehend only). */
    record Config(AiProvider provider, String model, String apiKey, String baseUrl, String keyId, String region) {}

    /** A model offered to the user; label is the provider's display name where it has one. */
    @Serdeable
    record ModelOption(String id, String label) {}

    boolean supports(AiProvider provider);

    /**
     * The models this key can use for rating, best / newest first. Providers without a model list API return the
     * fixed choice. Throws AiException (bad key, provider down).
     */
    default List<ModelOption> listModels(Config c) {
        return c.provider().models.stream().map(m -> new ModelOption(m, m)).toList();
    }

    /** The model actually used (differs from config for automatic selection), stored with each rating. */
    default String modelName(Config c) {
        return c.model();
    }

    /** Language models: the raw text of the model's JSON answer to the rating prompt. Throws AiException. */
    String complete(Config config, String system, String user);

    /** Rates one item: JSON {score, catalyst, summary}. Language models get the shared prompt. */
    default String answer(Config config, NewsItem item) {
        return complete(config, RatingPrompt.SYSTEM, RatingPrompt.user(item));
    }
}
