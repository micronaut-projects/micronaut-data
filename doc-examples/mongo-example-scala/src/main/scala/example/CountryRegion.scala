package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Relation}
import io.micronaut.data.model.naming.NamingStrategies

// tag::namingStrategy[]
@MappedEntity(namingStrategy = classOf[NamingStrategies.Raw])
case class CountryRegion(
// end::namingStrategy[]
  name: String,
  @Relation(Relation.Kind.MANY_TO_ONE) country: Country,
  @GeneratedValue @Id id: Long = 0
)
