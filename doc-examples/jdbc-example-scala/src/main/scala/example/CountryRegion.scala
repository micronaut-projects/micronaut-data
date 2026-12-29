package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Relation}
import io.micronaut.data.model.naming.NamingStrategies
import org.jspecify.annotations.Nullable

// tag::namingStrategy[]
@MappedEntity(namingStrategy = classOf[NamingStrategies.Raw])
case class CountryRegion(
// end::namingStrategy[]
  @GeneratedValue @Id id: Long = 0,
  name: String,
  @Relation(Relation.Kind.MANY_TO_ONE) @Nullable country: Country
// tag::namingStrategy[]
  // ...
)
// end::namingStrategy[]
