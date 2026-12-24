import { Introspected } from "java:io.micronaut.core.annotation";
import { BigDecimal } from "java:java.math";

@Introspected
export class Money {
    constructor(readonly amount: BigDecimal, readonly currency: string) {
    }
}
