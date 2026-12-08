package dev.momentumdesk.ai;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/**
 * An AI rating of one news item. userId null = the item's shared rating (seen by everyone while sharing is on);
 * otherwise the user's own. ratedBy: whose AI service produced it (counts against their daily limit).
 * score is null when the model could not rate it (see error).
 */
@MappedEntity("news_ratings")
public record NewsRating(
        @Id @GeneratedValue @Nullable Long id,
        Long newsId,
        @Nullable Long userId,
        @Nullable Short score,
        @Nullable String catalyst,
        @Nullable String summary,
        @Nullable String error,
        String provider,
        @Nullable String model,
        /** the configured AI service ({@link AiConnection}) that produced it */
        @Nullable Long aiProviderId,
        @Nullable Long ratedBy,
        @DateCreated @Nullable Instant createdAt) {}
