package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity(value = "TBL_ADDRESS", alias = "a")
case class Address(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  street: String,
  city: String
)
