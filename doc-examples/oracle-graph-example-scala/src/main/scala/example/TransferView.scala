package example

import io.micronaut.serde.annotation.Serdeable

import java.math.BigDecimal

// tag::view[]
@Serdeable
case class TransferView(source: String, target: String, amount: BigDecimal)
// end::view[]
