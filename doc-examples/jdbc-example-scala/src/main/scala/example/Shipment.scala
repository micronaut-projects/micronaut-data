package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import org.jspecify.annotations.Nullable

@MappedEntity(value = "TBL_SHIPMENT", alias = "sh")
case class Shipment(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  reference: String,
  country: String,
  @Nullable weight: java.lang.Double,
  @Nullable rate: java.lang.Double,
  trackingCode: String
)
