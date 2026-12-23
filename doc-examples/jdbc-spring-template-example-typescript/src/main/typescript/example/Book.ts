import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";

@MappedEntity
export class Book {
    constructor(
        @Id @GeneratedValue readonly id: long | null,
        readonly title: string,
        readonly pages: int
    ) {
    }
}
