import { Introspected } from "java:io.micronaut.core.annotation";
import type { int } from "micronaut";

@Introspected
export class Quantity {
    constructor(readonly amount: int) {
    }
}
