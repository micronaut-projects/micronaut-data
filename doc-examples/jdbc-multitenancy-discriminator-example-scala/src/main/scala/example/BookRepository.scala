package example

import io.micronaut.data.annotation.WithoutTenantId
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

import java.util

@JdbcRepository(dialect = Dialect.H2)
trait BookRepository extends CrudRepository[Book, Long]:

  override def findAll(): util.List[Book]

  @WithoutTenantId
  def findAll$WithoutTenancy(): util.List[Book]
