package example;

import io.micronaut.context.annotation.Requires;
import io.micronaut.data.annotation.Where;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.GenericRepository;

import java.util.List;

@JdbcRepository(dialect = Dialect.H2)
@Requires(notEnv = "oracle")
public interface UserRepositoryWithWhere extends GenericRepository<User, Long> {

    // ...

    @Where("@.userEnabled = false")
    List<User> findAll();
}
