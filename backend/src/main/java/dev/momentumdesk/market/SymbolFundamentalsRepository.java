package dev.momentumdesk.market;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface SymbolFundamentalsRepository extends CrudRepository<SymbolFundamentals, String> {
}
