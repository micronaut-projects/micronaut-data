package example

import io.micronaut.data.annotation.{GeneratedValue, Id, JsonView, JsonViewField, JsonViewGenerated}
import org.jspecify.annotations.Nullable

// tag::view[]
@JsonView(
  value = "EU_SHIPMENT_VIEW",
  entity = classOf[Shipment],
  where = "@.country IN ('FR', 'DE', 'IT')", // <1>
  hidden = Array("weight", "rate") // <2>
)
case class ShipmentView(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  reference: String,
  country: String,
  @JsonViewField(updatable = false) trackingCode: String, // <3>
  @Nullable @JsonViewGenerated(path = "$.weight * $.rate") cost: java.lang.Double, // <4>
  @Nullable @JsonViewGenerated(sql = "UPPER(@.reference)") label: String // <5>
)
// end::view[]
