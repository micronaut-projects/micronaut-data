package example

import io.micronaut.data.graph.runtime.{GraphValueEncoderRegistrar, GraphValueEncoders}
import jakarta.inject.Singleton

import java.util

// tag::registrar[]
@Singleton
class MoneyEncoderRegistrar extends GraphValueEncoderRegistrar:

  override def register(encoders: GraphValueEncoders): Unit =
    encoders.register(classOf[Money], (money, e) => util.Map.of( // <1>
      "amount", e.encode(money.amount.bigDecimal), // <2>
      "currency", money.currency
    ))
// end::registrar[]
