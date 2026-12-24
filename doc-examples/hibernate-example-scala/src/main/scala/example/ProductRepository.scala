package example

import example.ProductRepository.Specifications
import io.micronaut.data.annotation.sql.Procedure
import io.micronaut.data.annotation.{Join, Repository}
import io.micronaut.data.jpa.annotation.EntityGraph
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.repository.jpa.JpaSpecificationExecutor
import io.micronaut.data.repository.jpa.criteria.QuerySpecification
import io.reactivex.rxjava3.core.{Maybe, Single}
import jakarta.transaction.Transactional

import java.util
import java.util.concurrent.CompletableFuture

// tag::join[]
// tag::async[]
// tag::specifications[]
// tag::procedure[]
@Repository
trait ProductRepository extends CrudRepository[Product, Long], JpaSpecificationExecutor[Product]:
// end::join[]
// end::async[]
// end::specifications[]
// end::procedure[]

  // tag::join[]
  @Join(value = "manufacturer", `type` = Join.Type.FETCH) // <1>
  def list(): List[Product]
  // end::join[]

  // tag::entitygraph[]
  @EntityGraph(attributePaths = Array("manufacturer", "title")) // <1>
  override def findAll(): util.List[Product]
  // end::entitygraph[]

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

  // tag::procedure[]
  @Procedure(named = "calculateSum")
  def calculateSum(productId: Long): Long // <1>

  @Procedure("calculateSumInternal")
  def calculateSumCustom(productId: Long): Long // <2>
  // end::procedure[]

  // tag::specifications[]
  @Transactional
  def findByName(name: String, caseInsensitive: Boolean, includeBlank: Boolean): util.List[Product] =
    val specification =
      if caseInsensitive then Specifications.nameEqualsCaseInsensitive(name)
      else Specifications.nameEquals(name)
    findAll(if includeBlank then specification.or(Specifications.nameEquals("")) else specification)
  // end::specifications[]

// tag::specifications[]
object ProductRepository:

  // tag::spec[]
  object Specifications:

    def nameEquals(name: String): QuerySpecification[Product] =
      (root, query, criteriaBuilder) => criteriaBuilder.equal(root.get[String]("name"), name)

    def nameEqualsCaseInsensitive(name: String): QuerySpecification[Product] =
      (root, query, criteriaBuilder) =>
        criteriaBuilder.equal(criteriaBuilder.lower(root.get("name")), name.toLowerCase)
  // end::spec[]
// end::specifications[]
