package dev.momentumdesk.broker;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface OrderRecordRepository extends CrudRepository<OrderRecord, Long> {
    List<OrderRecord> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable page);
}
