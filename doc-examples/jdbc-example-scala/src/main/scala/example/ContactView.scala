package example

import io.micronaut.data.annotation.{GeneratedValue, Id, JsonView}

import java.time.LocalDateTime

// tag::record-example[]
@JsonView(value = "CONTACT_VIEW", alias = "cv", entity = classOf[Contact])
case class ContactView(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  name: String,
  age: Int,
  startDateTime: LocalDateTime,
  active: Boolean
)
// end::record-example[]
