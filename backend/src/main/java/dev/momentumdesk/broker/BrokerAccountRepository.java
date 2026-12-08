package dev.momentumdesk.broker;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface BrokerAccountRepository extends CrudRepository<BrokerAccount, Long> {
    List<BrokerAccount> findByUserIdOrderByIdAsc(Long userId);

    Optional<BrokerAccount> findByIdAndUserId(Long id, Long userId);

    List<BrokerAccount> findByType(BrokerType type);
}
