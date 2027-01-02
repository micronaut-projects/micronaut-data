import { Introspected } from "java:io.micronaut.core.annotation";

@Introspected
export class ItemPrice {
    constructor(readonly price: number) {
    }
}
