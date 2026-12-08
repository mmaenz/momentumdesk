package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;
import io.micronaut.core.annotation.Nullable;

/**
 * An AI or rule rating of a news item was stored (score 1 = very negative … 5 = very positive). userId: the rating's
 * owner, null = the shared rating everyone sees.
 */
public record NewsRated(NewsItem item, int score, @Nullable Long userId, @Nullable String catalyst,
                        @Nullable String summary) {

    static NewsRated of(NewsItem item, NewsRating saved) {
        return new NewsRated(item, saved.score(), saved.userId(), saved.catalyst(), saved.summary());
    }
}
