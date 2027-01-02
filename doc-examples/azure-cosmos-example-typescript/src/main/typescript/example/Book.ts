import { DateCreated, DateUpdated, GeneratedValue, Id, MappedEntity, MappedProperty } from "java:io.micronaut.data.annotation";
import { PartitionKey } from "java:io.micronaut.data.cosmos.annotation";
import { Date } from "java:java.util";
import type { int } from "micronaut";
import { ItemPrice } from "./ItemPrice";
import { ItemPriceAttributeConverter } from "./ItemPriceAttributeConverter";

// tag::book[]
@MappedEntity
export class Book {
    @Id
    @GeneratedValue
    @PartitionKey
    id: string | null = null;

    @MappedProperty({ converter: ItemPriceAttributeConverter })
    itemPrice: ItemPrice | null = null;

    @DateCreated
    createdDate: Date | null = null;

    @DateUpdated
    updatedDate: Date | null = null;

    constructor(public title: string, public pages: int) {
    }
}
// end::book[]
