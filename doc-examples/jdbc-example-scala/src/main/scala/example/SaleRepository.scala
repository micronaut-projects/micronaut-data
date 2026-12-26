package example

import io.micronaut.data.annotation.Join
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

import java.util.Optional

@JdbcRepository(dialect = Dialect.H2)
trait SaleRepository extends CrudRepository[Sale, Long]:

  @Join("product")
  @Join("product.manufacturer")
  override def findById(id: Long): Optional[Sale]

  @Join("product")
  @Join("product.manufacturer")
  def findByQuantity(quantity: Quantity): Optional[Sale]
