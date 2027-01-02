import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { Manufacturer } from "./Manufacturer";

@MappedEntity
export class Product {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public name: string,
        @Relation(Relation.Kind.MANY_TO_ONE) public manufacturer: Manufacturer | null
    ) {
    }
}
