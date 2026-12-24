package example.notification

import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

@JdbcRepository(dialect = Dialect.ORACLE)
trait LibraryRepository extends CrudRepository[Library, Long]:

  def findByCapacityGreaterThanEquals(capacity: Int): List[Library]
