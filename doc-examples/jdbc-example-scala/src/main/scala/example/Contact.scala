package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

import java.time.LocalDateTime

@MappedEntity(value = "TBL_CONTACT", alias = "c")
case class Contact(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  name: String,
  age: Int,
  active: Boolean,
  startDateTime: LocalDateTime
)
