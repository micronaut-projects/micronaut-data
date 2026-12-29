package example

import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.{Page, Pageable, Sort}
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.repository.jpa.JpaSpecificationExecutor
import io.micronaut.data.repository.jpa.criteria.{DeleteSpecification, PredicateSpecification, QuerySpecification, UpdateSpecification}

import java.util
import java.util.Optional

// tag::repository[]
@JdbcRepository(dialect = Dialect.H2)
trait PersonRepository extends CrudRepository[Person, Long], JpaSpecificationExecutor[Person]:
// end::repository[]

  // tag::find[]
  override def findOne(spec: PredicateSpecification[Person]): Optional[Person]

  override def findOne(spec: QuerySpecification[Person]): Optional[Person]

  override def findAll(spec: PredicateSpecification[Person]): util.List[Person]

  override def findAll(spec: QuerySpecification[Person]): util.List[Person]

  override def findAll(spec: PredicateSpecification[Person], sort: Sort): util.List[Person]

  override def findAll(spec: QuerySpecification[Person], sort: Sort): util.List[Person]

  override def findAll(spec: PredicateSpecification[Person], pageable: Pageable): Page[Person]

  override def findAll(spec: QuerySpecification[Person], pageable: Pageable): Page[Person]
  // end::find[]

  // tag::count[]
  override def count(spec: PredicateSpecification[Person]): Long

  override def count(spec: QuerySpecification[Person]): Long
  // end::count[]

  // tag::update[]
  override def updateAll(spec: UpdateSpecification[Person]): Long
  // end::update[]

  // tag::delete[]
  override def deleteAll(spec: PredicateSpecification[Person]): Long

  override def deleteAll(spec: DeleteSpecification[Person]): Long
  // end::delete[]

object PersonRepository:

  // tag::specifications[]
  // tag::allSpecifications[]
  object Specifications:

    def nameEquals(name: String): PredicateSpecification[Person] =
      (root, criteriaBuilder) => criteriaBuilder.equal(root.get[String]("name"), name)

    def longNameEquals(longName: String): PredicateSpecification[Person] =
      (root, criteriaBuilder) => criteriaBuilder.equal(root.get[String]("longName"), longName)

    def ageIsLessThan(age: Int): PredicateSpecification[Person] =
      (root, criteriaBuilder) => criteriaBuilder.lessThan(root.get[Integer]("age"), Integer.valueOf(age))
    // end::specifications[]

    def setNewName(newName: String): UpdateSpecification[Person] =
      (root, query, criteriaBuilder) =>
        // tag::setUpdate[]
        query.set(root.get[String]("name"), newName)
        // end::setUpdate[]
        null
  // end::allSpecifications[]
