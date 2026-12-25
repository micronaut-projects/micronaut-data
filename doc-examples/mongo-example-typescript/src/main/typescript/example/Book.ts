import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { ObjectId } from "java:org.bson.types";
import type { int } from "micronaut";

// tag::book[]
@MappedEntity
export class Book {
    @Id
    @GeneratedValue
    id: ObjectId | null = null;

    constructor(public title: string, public pages: int) {
    }
}
// end::book[]
