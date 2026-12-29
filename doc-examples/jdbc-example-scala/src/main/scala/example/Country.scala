package example

import io.micronaut.data.annotation.{AutoPopulated, Id, MappedEntity, Relation}

import java.util
import java.util.UUID

// tag::country[]
@MappedEntity
case class Country(
  @Id @AutoPopulated uuid: UUID,
  name: String,
  @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "country") regions: util.Set[CountryRegion] = util.Set.of()
)
// end::country[]
