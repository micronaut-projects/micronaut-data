import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { Book } from "./Book";

/** A book review. */
@MappedEntity
export class Review {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public reviewer: string,
        public content: string,
        @Relation(Relation.Kind.MANY_TO_ONE) public book: Book | null = null
    ) {
    }
}
