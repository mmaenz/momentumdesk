package dev.momentumdesk.ai;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AiConnectionRepository extends CrudRepository<AiConnection, Long> {
    List<AiConnection> findByUserIdOrderByPositionAndId(Long userId);

    Optional<AiConnection> findByIdAndUserId(Long id, Long userId);

    boolean existsByUserIdAndEnabled(Long userId, boolean enabled);

    /** Enabled services other users share, oldest owner first (order of the FAILOVER fallbacks). */
    List<AiConnection> findBySharedAndEnabledAndUserIdNotEqualOrderByUserIdAndPositionAndId(boolean shared, boolean enabled, Long userId);

    List<AiConnection> findBySharedAndEnabledOrderByUserIdAndPositionAndId(boolean shared, boolean enabled);
}
