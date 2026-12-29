package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Reservable}
import jakarta.validation.constraints.PositiveOrZero

// tag::reservable[]
@MappedEntity("account")
case class Account(
  name: String,
  @Reservable @PositiveOrZero balance: Long,
  @Id @GeneratedValue id: Long = 0
)
// end::reservable[]
