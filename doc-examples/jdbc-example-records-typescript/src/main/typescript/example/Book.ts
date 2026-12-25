import { DateCreated, GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";

@MappedEntity // <1>
export class Book {
    constructor(
        @Id @GeneratedValue readonly id: long | null, // <2>
        @DateCreated readonly dateCreated: Date | null,
        readonly title: string,
        readonly pages: int
    ) {
    }
}
