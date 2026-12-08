package dev.momentumdesk.news;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.List;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface NewsRepository extends CrudRepository<NewsItem, Long> {
    /**
     * What the automatic rating sweep rates (the "AI rate" button rates any item): press releases, Alpaca's news and
     * SEC 8-K filings that report a relevant Item ({@link dev.momentumdesk.ai.FilingRules#RATED_ITEMS}); not other
     * 8-Ks (officer changes, votes, Reg FD…), other filings (6-K, S-1, 424B…), other news feeds or halts.
     */
    String AUTO_RATED = "(n.kind = 'PRESS_RELEASE' OR (n.kind = 'NEWS' AND n.source_id = 'alpaca')"
            + " OR (n.kind = 'FILING' AND n.title LIKE '8-K - %' AND n.summary ~ '"
            + dev.momentumdesk.ai.FilingRules.RATED_ITEMS + "'))";

    boolean existsByUrl(String url);

    List<NewsItem> findAllOrderByPublishedAtDesc(Pageable page);

    List<NewsItem> findBySymbolsNotEqualOrderByPublishedAtDesc(String empty, Pageable page);

    List<NewsItem> findBySymbolsContainsOrderByPublishedAtDesc(String token, Pageable page);

    List<NewsItem> findBySourceIdOrderByPublishedAtDesc(String sourceId, Pageable page);

    List<NewsItem> findByPublishedAtGreaterThan(Instant since);

    void deleteByPublishedAtLessThan(Instant before);

    /**
     * Possible copies of a release: same normalised headline, or one cut off (prefix of at least 50 characters), within
     * a time range. The key contains only [a-z0-9 ], so it is safe in LIKE patterns.
     */
    @Query(value = """
            SELECT n.* FROM news_items n
             WHERE n.title_key IS NOT NULL AND n.published_at BETWEEN :from AND :to AND n.id <> :exceptId
               AND (n.title_key = :key
                    OR (length(:key) >= 50 AND n.title_key LIKE :key || '%')
                    OR (length(n.title_key) >= 50 AND :key LIKE n.title_key || '%'))
             ORDER BY n.id LIMIT 20""", nativeQuery = true)
    List<NewsItem> findSameTitle(String key, Instant from, Instant to, long exceptId);

    /**
     * Press releases and news of other sources tagged with one of the symbols (space separated, e.g. "ABC XYZ") in a
     * time range: the candidates for a reworded copy of the same story ({@link Duplicates#rewrite}).
     */
    @Query(value = """
            SELECT n.* FROM news_items n
             WHERE n.kind IN ('PRESS_RELEASE', 'NEWS') AND n.symbols <> '' AND n.published_at BETWEEN :from AND :to
               AND n.id <> :exceptId AND n.source_id IS DISTINCT FROM :sourceId
               AND EXISTS (SELECT 1 FROM unnest(string_to_array(:symbols, ' ')) t WHERE n.symbols LIKE '%,' || t || ',%')
             ORDER BY n.id LIMIT 50""", nativeQuery = true)
    List<NewsItem> findNearOtherSource(String symbols, @Nullable String sourceId, Instant from, Instant to, long exceptId);

    @Query(value = "UPDATE news_items SET title_key = :key WHERE id = :id", nativeQuery = true)
    void setTitleKey(long id, String key);

    /** Items not yet checked for duplicates (existing rows after the upgrade), oldest first. */
    @Query(value = """
            SELECT n.* FROM news_items n
             WHERE n.title_key IS NULL AND n.kind IN ('PRESS_RELEASE', 'NEWS')
             ORDER BY n.id LIMIT :limit""", nativeQuery = true)
    List<NewsItem> findUnkeyed(int limit);

    /**
     * Ticker-tagged items since a point in time without a rating for this user yet, newest first. Halts excluded.
     * Rated = own rating, one their AI produced, or (shared = true) the item's shared rating.
     */
    @Query(value = """
            SELECT n.* FROM news_items n
             WHERE n.symbols <> '' AND """ + AUTO_RATED + """
               AND n.published_at > :since
               AND NOT EXISTS (SELECT 1 FROM news_ratings r WHERE r.news_id = n.id
                               AND (r.user_id = :userId OR r.rated_by = :userId OR (:shared AND r.user_id IS NULL)))
               AND NOT EXISTS (SELECT 1 FROM news_rating_skips k WHERE k.news_id = n.id AND k.user_id = :userId)
             ORDER BY n.published_at DESC LIMIT :limit""", nativeQuery = true)
    List<NewsItem> findUnrated(long userId, boolean shared, Instant since, int limit);

    /** Like findUnrated, restricted to items tagged with one of the symbols (space separated, e.g. "ABC XYZ"). */
    @Query(value = """
            SELECT n.* FROM news_items n
             WHERE n.symbols <> '' AND """ + AUTO_RATED + """
               AND n.published_at > :since
               AND EXISTS (SELECT 1 FROM unnest(string_to_array(:symbols, ' ')) t WHERE n.symbols LIKE '%,' || t || ',%')
               AND NOT EXISTS (SELECT 1 FROM news_ratings r WHERE r.news_id = n.id
                               AND (r.user_id = :userId OR r.rated_by = :userId OR (:shared AND r.user_id IS NULL)))
             ORDER BY n.published_at DESC LIMIT :limit""", nativeQuery = true)
    List<NewsItem> findUnratedFor(long userId, boolean shared, Instant since, String symbols, int limit);
}
