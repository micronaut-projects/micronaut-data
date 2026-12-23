import { TypeDef } from "java:io.micronaut.data.annotation";
import { DataType } from "java:io.micronaut.data.model";
import type { int } from "micronaut";
import { QuantityAttributeConverter } from "./QuantityAttributeConverter";

@TypeDef({ type: DataType.INTEGER, converter: QuantityAttributeConverter })
export class Quantity {
    constructor(readonly amount: int) {
    }
}
