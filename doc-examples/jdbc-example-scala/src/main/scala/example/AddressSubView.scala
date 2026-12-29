package example

import io.micronaut.data.annotation.{Embeddable, GeneratedValue, Id, JsonSubView, JsonView, MappedProperty}

@Embeddable
// tag::record-example[]
@JsonSubView(entity = classOf[Address], operations = Array(JsonView.Operation.UPDATE, JsonView.Operation.INSERT))
case class AddressSubView(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) @MappedProperty("id") addressID: Long,
  street: String
)
// end::record-example[]
