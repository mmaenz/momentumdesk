package dev.momentumdesk.news;

import dev.momentumdesk.ai.RatingView;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;

/** What browsers get for a news item; rating is the requesting user's AI rating, if any. */
@Serdeable
public record NewsView(Long id, String source, String sourceId, String kind, String title, String url,
                       @Nullable String summary, List<String> symbols, Instant publishedAt, @Nullable RatingView rating,
                       /** price recording started by this item: RECORDING (running) or RECORDED (ended); null: none */
                       @Nullable String recording) {

    public static NewsView of(NewsItem n, RatingView rating) {
        return of(n, rating, null);
    }

    public static NewsView of(NewsItem n, RatingView rating, String recording) {
        return new NewsView(n.id(), n.source(), n.sourceId(), n.kind(), n.title(), n.url(), n.summary(), n.symbolList(),
                n.publishedAt(), rating, recording);
    }
}
