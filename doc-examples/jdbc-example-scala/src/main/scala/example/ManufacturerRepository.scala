package example

import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.GenericRepository

@JdbcRepository(dialect = Dialect.H2)
trait ManufacturerRepository extends GenericRepository[Manufacturer, Long]:

  def findByName(name: String): Manufacturer

  def save(name: String): Manufacturer

  def deleteAll(): Unit
