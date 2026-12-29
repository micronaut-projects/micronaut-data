package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, MappedProperty, Relation}
import org.bson.types.ObjectId

@MappedEntity
case class Sale(
  @Relation(Relation.Kind.MANY_TO_ONE) product: Product,
  @MappedProperty(converter = classOf[QuantityAttributeConverter]) quantity: Quantity,
  @Id @GeneratedValue id: ObjectId = null
)
