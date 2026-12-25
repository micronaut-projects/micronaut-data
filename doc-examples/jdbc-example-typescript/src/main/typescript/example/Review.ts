import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

/** A book review. */
@MappedEntity
export class Review {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public reviewer: string,
        public content: string
    ) {
    }
}
