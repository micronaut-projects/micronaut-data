import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";
import { Review } from "./Review";

@MappedEntity
export class Book {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public title: string,
        public pages: int,
        @Relation({ value: Relation.Kind.ONE_TO_MANY, mappedBy: "book", cascade: Relation.Cascade.ALL })
        public reviews: Review[] = []
    ) {
    }
}
