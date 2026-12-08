package dev.momentumdesk.news;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * symbols is comma separated with leading and trailing comma (",ABC,XYZ,") for LIKE queries.
 * sourceId: the NewsAdapter id; kind: NewsAdapter.Kind; body: release text for AI comprehension (not sent to browsers).
 */
@MappedEntity("news_items")
public record NewsItem(
        @Id @GeneratedValue @Nullable Long id,
        String source,
        @Nullable String sourceId,
        String kind,
        String title,
        String url,
        @Nullable String summary,
        @Nullable String body,
        String symbols,
        Instant publishedAt,
        @DateCreated @Nullable Instant createdAt) {

    public List<String> symbolList() {
        return Arrays.stream(symbols.split(",")).filter(s -> !s.isBlank()).toList();
    }

    public static String joinSymbols(List<String> list) {
        String s = list.isEmpty() ? "" : "," + String.join(",", list) + ",";
        return s.length() > 500 ? s.substring(0, s.lastIndexOf(',', 499) + 1) : s;
    }
}
