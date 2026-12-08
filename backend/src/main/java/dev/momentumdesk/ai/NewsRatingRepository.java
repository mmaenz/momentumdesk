package dev.momentumdesk.ai;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface NewsRatingRepository extends CrudRepository<NewsRating, Long> {
    List<NewsRating> findByUserIdAndNewsIdIn(Long userId, Collection<Long> newsIds);

    /**
     * Ratings a user may see for these items: their own, the shared ones while sharing is on, and always the shared
     * ones their own AI produced. Several per item possible: own wins (see {@link #pick}).
     */
    @Query(value = """
            SELECT r.* FROM news_ratings r
             WHERE r.news_id IN (:newsIds)
               AND (r.user_id = :userId OR (r.user_id IS NULL AND (:shared OR r.rated_by = :userId)))""", nativeQuery = true)
    List<NewsRating> findVisible(long userId, boolean shared, Collection<Long> newsIds);

    /** Like findVisible, for everything rated since a point in time (scanner catalyst column). */
    @Query(value = """
            SELECT r.* FROM news_ratings r
             WHERE r.created_at > :since
               AND (r.user_id = :userId OR (r.user_id IS NULL AND (:shared OR r.rated_by = :userId)))""", nativeQuery = true)
    List<NewsRating> findVisibleSince(long userId, boolean shared, Instant since);

    /** One rating per item: the user's own over the shared one. */
    static List<NewsRating> pick(List<NewsRating> visible) {
        java.util.Map<Long, NewsRating> by = new java.util.LinkedHashMap<>();
        for (NewsRating r : visible) by.merge(r.newsId(), r, (a, b) -> a.userId() != null ? a : b);
        return List.copyOf(by.values());
    }

    Optional<NewsRating> findByNewsIdAndUserIdIsNull(Long newsId);

    boolean existsByNewsIdAndUserIdIsNull(Long newsId);

    /** Ratings the user's AI produced today (own and shared): their daily limit. */
    long countByRatedByAndCreatedAtGreaterThan(Long ratedBy, Instant since);

    long countByAiProviderIdAndCreatedAtGreaterThan(Long aiProviderId, Instant since);

    void deleteByUserIdAndNewsId(Long userId, Long newsId);
}
