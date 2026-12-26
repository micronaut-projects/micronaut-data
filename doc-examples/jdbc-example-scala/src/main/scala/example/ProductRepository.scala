package example

import io.micronaut.data.annotation.{Join, Query}
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import io.reactivex.rxjava3.core.{Maybe, Single}

import java.util.Optional
import java.util.concurrent.CompletableFuture

// tag::join[]
// tag::async[]
@JdbcRepository(dialect = Dialect.H2)
trait ProductRepository extends CrudRepository[Product, Long]:
// end::join[]
// end::async[]

  // tag::join[]
  @Join(value = "manufacturer", `type` = Join.Type.FETCH) // <1>
  def list(): List[Product]
  // end::join[]

  // tag::async[]
  @Join("manufacturer")
  def findByNameContains(str: String): CompletableFuture[Product]

  def countByManufacturerName(name: String): CompletableFuture[Long]
  // end::async[]

  // tag::reactive[]
  @Join("manufacturer")
  def queryByNameContains(str: String): Maybe[Product]

  def countDistinctByManufacturerName(name: String): Single[Long]
  // end::reactive[]

  // tag::native[]
  @Query("""
    SELECT *, m_.name as m_name, m_.id as m_id
    FROM product p
    INNER JOIN manufacturer m_ ON p.manufacturer_id = m_.id
    WHERE p.name like :name limit 5""")
  @Join(value = "manufacturer", alias = "m_")
  def searchProducts(name: String): List[Product]
  // end::native[]

  @Join("manufacturer")
  def findByName(name: String): Optional[Product]
