package example

import io.micronaut.data.annotation.{Id, MappedEntity, Relation}
import io.micronaut.data.cosmos.annotation.{ETag, PartitionKey}
import org.jspecify.annotations.Nullable

import java.util

// tag::relations[]
@MappedEntity
case class Family(
  @Id
  id: String,
  @PartitionKey
  lastName: String,
  @Relation(Relation.Kind.EMBEDDED)
  address: Address,
  @Relation(Relation.Kind.ONE_TO_MANY)
  children: util.List[Child],
  // end::relations[]
  registered: Boolean = false,
  @Nullable registeredDate: util.Date = null,
  @Nullable tags: Array[String] = null,
  // tag::locking[]
  @ETag
  var documentVersion: String = null
  // end::locking[]
)
