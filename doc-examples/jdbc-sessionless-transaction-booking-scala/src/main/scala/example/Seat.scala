package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import org.jspecify.annotations.Nullable

@MappedEntity
case class Seat(
  flightId: String,
  seatId: String,
  customerId: String,
  @Nullable status: String = null,
  @Id @GeneratedValue(GeneratedValue.Type.SEQUENCE) id: Long = 0
)
