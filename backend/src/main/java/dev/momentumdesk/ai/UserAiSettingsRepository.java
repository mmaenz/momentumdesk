package dev.momentumdesk.ai;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface UserAiSettingsRepository extends CrudRepository<UserAiSettings, Long> {
    List<UserAiSettings> findByAutoRate(boolean autoRate);
}
