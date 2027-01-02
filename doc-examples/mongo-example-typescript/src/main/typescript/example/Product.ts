import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import { ObjectId } from "java:org.bson.types";
import { Manufacturer } from "./Manufacturer";

@MappedEntity("${mapping.custom.product}")
export class Product {
    @Id
    @GeneratedValue
    id: ObjectId | null = null;

    constructor(
        readonly name: string,
        @Relation(Relation.Kind.MANY_TO_ONE) readonly manufacturer: Manufacturer | null
    ) {
    }
}
