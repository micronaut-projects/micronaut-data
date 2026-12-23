import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";

@MappedEntity
export class Book {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(public title: string, public pages: int) {
    }
}
