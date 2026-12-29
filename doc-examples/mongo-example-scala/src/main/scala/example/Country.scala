package example

import io.micronaut.data.annotation.{Id, MappedEntity, Relation}
import org.bson.types.ObjectId

import java.util

// tag::country[]
@MappedEntity // <1>
case class Country(
  @Id id: ObjectId, // <2>
  @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "country") regions: util.Set[CountryRegion], // <3>
  name: String // <4>
)
// end::country[]
