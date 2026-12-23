import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { Product } from "./Product";
import { Quantity } from "./Quantity";

@MappedEntity
export class Sale {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        @Relation(Relation.Kind.MANY_TO_ONE) public product: Product,
        public quantity: Quantity
    ) {
    }
}
