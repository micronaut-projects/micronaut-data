import { GeneratedValue, Id, MappedEntity, MappedProperty, Relation } from "java:io.micronaut.data.annotation";
import { ObjectId } from "java:org.bson.types";
import { Product } from "./Product";
import { Quantity } from "./Quantity";
import { QuantityAttributeConverter } from "./QuantityAttributeConverter";

@MappedEntity
export class Sale {
    @Id
    @GeneratedValue
    id: ObjectId | null = null;

    constructor(
        @Relation(Relation.Kind.MANY_TO_ONE) readonly product: Product,
        @MappedProperty({ converter: QuantityAttributeConverter }) readonly quantity: Quantity
    ) {
    }
}
