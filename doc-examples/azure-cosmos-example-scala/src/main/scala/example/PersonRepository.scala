package example

import io.micronaut.data.cosmos.annotation.CosmosRepository
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.repository.jpa.JpaSpecificationExecutor
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification

// tag::repository[]
@CosmosRepository
trait PersonRepository extends CrudRepository[Person, String], JpaSpecificationExecutor[Person]
// end::repository[]

object PersonRepository:

  def nameEquals(name: String): PredicateSpecification[Person] =
    (root, criteriaBuilder) => criteriaBuilder.equal(root.get("name"), name)

  def ageIsLessThan(age: Int): PredicateSpecification[Person] =
    (root, criteriaBuilder) => criteriaBuilder.lessThan(root.get[Integer]("age"), age)
