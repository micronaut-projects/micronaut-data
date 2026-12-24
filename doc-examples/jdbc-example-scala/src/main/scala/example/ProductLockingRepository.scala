package example

import io.micronaut.data.annotation.Join
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

import java.util.Optional

// tag::forUpdate[]
@JdbcRepository(dialect = Dialect.H2)
trait ProductLockingRepository extends CrudRepository[Product, Long]:

  @Join("manufacturer")
  def findByIdForUpdate(id: Long): Optional[Product]

  @Join("manufacturer")
  def findAllOrderByNameForUpdate(): List[Product]

  @Join("manufacturer")
  def findByNameForUpdate(name: String): List[Product]
// end::forUpdate[]
