package example

import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.repository.jpa.JpaSpecificationExecutor
import io.micronaut.data.repository.jpa.criteria.{PredicateSpecification, UpdateSpecification}
import org.bson.types.ObjectId

// tag::repository[]
@MongoRepository
trait PersonRepository extends CrudRepository[Person, ObjectId], JpaSpecificationExecutor[Person]:
// end::repository[]

  // tag::method_collection_contains[]
  def findByInterestsCollectionContains(interest: String): List[Person]
  // end::method_collection_contains[]

object PersonRepository:

  object Specifications:

    def nameEquals(name: String): PredicateSpecification[Person] =
      (root, criteriaBuilder) => criteriaBuilder.equal(root.get[String]("name"), name)

    def ageIsLessThan(age: Int): PredicateSpecification[Person] =
      (root, criteriaBuilder) => criteriaBuilder.lessThan(root.get[Integer]("age"), Integer.valueOf(age))

    def setNewName(newName: String): UpdateSpecification[Person] =
      (root, query, criteriaBuilder) =>
        query.set(root.get[String]("name"), newName)
        null

    // tag::spec_array_contains[]
    def interestsContains(interest: String): PredicateSpecification[Person] =
      (root, criteriaBuilder) =>
        criteriaBuilder.asInstanceOf[PersistentEntityCriteriaBuilder]
          .arrayContains(root.get("interests"), criteriaBuilder.literal(interest))
    // end::spec_array_contains[]
