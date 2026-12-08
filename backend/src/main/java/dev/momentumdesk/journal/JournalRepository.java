package dev.momentumdesk.journal;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface JournalRepository extends CrudRepository<JournalEntry, Long> {
    List<JournalEntry> findByUserIdOrderByEntryTimeDesc(Long userId);

    Optional<JournalEntry> findByIdAndUserId(Long id, Long userId);

    List<JournalEntry> findByUserIdAndSource(Long userId, String source);

    /** Closed trades whose exit lies in [from, to). */
    List<JournalEntry> findByUserIdAndExitTimeGreaterThanEqualsAndExitTimeLessThanOrderByExitTimeAsc(Long userId, Instant from, Instant to);

    long countByUserIdAndExitTimeIsNull(Long userId);

    List<JournalEntry> findByUserIdAndExitTimeIsNotNull(Long userId);
}
