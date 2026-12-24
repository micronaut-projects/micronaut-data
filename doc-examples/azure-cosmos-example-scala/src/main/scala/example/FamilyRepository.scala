package example

import com.azure.cosmos.models.PartitionKey
import io.micronaut.data.annotation.{Id, Join, Query}
import io.micronaut.data.cosmos.annotation.CosmosRepository
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import io.micronaut.data.repository.PageableRepository
import io.micronaut.data.repository.jpa.JpaSpecificationExecutor
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import org.jspecify.annotations.Nullable

import java.util
import java.util.Optional

@CosmosRepository
trait FamilyRepository extends PageableRepository[Family, String], JpaSpecificationExecutor[Family]:

  // tag::partitionkey[]
  def queryById(id: String, partitionKey: PartitionKey): Optional[Family]

  def updateRegistered(@Id id: String, registered: Boolean, partitionKey: PartitionKey): Unit

  def deleteByLastName(lastName: String, partitionKey: PartitionKey): Unit

  def deleteById(id: String, partitionKey: PartitionKey): Unit
  // end::partitionkey[]

  // tag::relations[]
  def findByAddressStateAndAddressCityOrderByAddressCity(state: String, city: String): List[Family]

  def updateByAddressCounty(county: String, registered: Boolean, @Nullable registeredDate: util.Date): Unit

  @Join(value = "children.pets", alias = "pets")
  def findByChildrenPetsType(`type`: PetType): List[Family]

  def findChildrenByChildrenPetsGivenName(name: String): List[Child]
  // end::relations[]

  // tag::method_array_contains[]
  def findByTagsArrayContains(tag: String): List[Family]
  // end::method_array_contains[]

  // tag::array_contains_partial[]
  @Query("SELECT DISTINCT VALUE f FROM family f WHERE ARRAY_CONTAINS(f.children, :gender, true)")
  def childrenArrayContainsGender(gender: util.Map.Entry[String, Object]): List[Family]
  // end::array_contains_partial[]

object FamilyRepository:

  // tag::predicate_array_contains[]
  def tagsContain(tag: String): PredicateSpecification[Family] =
    (root, criteriaBuilder) =>
      criteriaBuilder.asInstanceOf[PersistentEntityCriteriaBuilder]
        .arrayContains(root.get("tags"), criteriaBuilder.literal(tag))
  // end::predicate_array_contains[]

  // tag::predicate_array_contains_partial[]
  def childrenArrayContainsGender(gender: GenderAware): PredicateSpecification[Family] =
    (root, criteriaBuilder) =>
      criteriaBuilder.asInstanceOf[PersistentEntityCriteriaBuilder]
        .arrayContains(root.join("children"), criteriaBuilder.literal(gender))
  // end::predicate_array_contains_partial[]
