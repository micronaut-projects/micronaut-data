import { ConversionContext } from "java:io.micronaut.core.convert";
import { AttributeConverter } from "java:io.micronaut.data.model.runtime.convert";
import { Singleton } from "java:jakarta.inject";
import type { int } from "micronaut";
import { Quantity } from "./Quantity";

@Singleton // <1>
export class QuantityAttributeConverter implements AttributeConverter<Quantity, int> {
    convertToPersistedValue(quantity: Quantity | null, context: ConversionContext): int | null { // <2>
        return quantity === null ? null : quantity.amount;
    }

    convertToEntityValue(value: int | null, context: ConversionContext): Quantity | null { // <3>
        return value === null ? null : new Quantity(value);
    }
}
