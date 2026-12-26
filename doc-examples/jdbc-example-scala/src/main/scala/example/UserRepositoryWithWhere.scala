package example

import io.micronaut.data.annotation.Where
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.GenericRepository

@JdbcRepository(dialect = Dialect.H2)
trait UserRepositoryWithWhere extends GenericRepository[User, Long]:

  // ...

  @Where("@.userEnabled = false")
  def findAll(): List[User]
