import { ConversionContext } from "java:io.micronaut.core.convert";
import { AttributeConverter } from "java:io.micronaut.data.model.runtime.convert";
import { Singleton } from "java:jakarta.inject";
import { ItemPrice } from "./ItemPrice";

@Singleton // <1>
export class ItemPriceAttributeConverter implements AttributeConverter<ItemPrice, number> {
    convertToPersistedValue(itemPrice: ItemPrice | null, context: ConversionContext): number | null { // <2>
        return itemPrice === null ? null : itemPrice.price;
    }

    convertToEntityValue(value: number | null, context: ConversionContext): ItemPrice | null { // <3>
        return value === null ? null : new ItemPrice(value);
    }
}
