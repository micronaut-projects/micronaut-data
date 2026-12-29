package example

import io.micronaut.data.annotation.{GeneratedValue, Id, Index, MappedEntity}

// tag::upsert-entity[]
@MappedEntity
@Index(columns = Array("email"), unique = true)
case class Passenger(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  email: String,
  firstName: String,
  lastName: String
)
// end::upsert-entity[]
