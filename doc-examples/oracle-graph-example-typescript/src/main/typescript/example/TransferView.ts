import { Serdeable } from "java:io.micronaut.serde.annotation";
import { BigDecimal } from "java:java.math";

// tag::view[]
@Serdeable
export class TransferView {
    constructor(readonly source: string, readonly target: string, readonly amount: BigDecimal) {
    }
}
// end::view[]
