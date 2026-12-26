package example

import io.micronaut.data.annotation.{DateCreated, DateUpdated, GeneratedValue, Id, MappedEntity, MappedProperty}
import io.micronaut.data.cosmos.annotation.PartitionKey
import org.jspecify.annotations.Nullable

import java.util.Date

// tag::book[]
@MappedEntity
case class Book(
  title: String,
  pages: Int,
  @MappedProperty(converter = classOf[ItemPriceAttributeConverter])
  @Nullable
  itemPrice: ItemPrice = null,
  @DateCreated createdDate: Date = null,
  @DateUpdated updatedDate: Date = null,
  @Id @GeneratedValue @PartitionKey var id: String = null
)
// end::book[]
