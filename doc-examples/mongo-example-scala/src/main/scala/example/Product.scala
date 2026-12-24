package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Relation}
import org.bson.types.ObjectId
import org.jspecify.annotations.Nullable

@MappedEntity("${mapping.custom.product}")
case class Product(
  name: String,
  @Nullable @Relation(Relation.Kind.MANY_TO_ONE) manufacturer: Manufacturer,
  @Id @GeneratedValue id: ObjectId = null
)
