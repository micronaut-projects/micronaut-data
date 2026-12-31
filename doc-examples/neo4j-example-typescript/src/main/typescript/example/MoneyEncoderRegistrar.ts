import { GraphValueEncoderRegistrar, GraphValueEncoders } from "java:io.micronaut.data.graph.runtime";
import { Singleton } from "java:jakarta.inject";
import { Money } from "./Money";

// tag::registrar[]
@Singleton
export class MoneyEncoderRegistrar implements GraphValueEncoderRegistrar {
    register(encoders: GraphValueEncoders): void {
        encoders.register(Money, (money, e) => ({ // <1>
            amount: e.encode(money.amount), // <2>
            currency: money.currency
        }));
    }
}
// end::registrar[]
