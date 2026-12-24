import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { Searchable, SearchField, SearchWeight } from "java:io.micronaut.data.annotation.search";
import { Vector } from "java:io.micronaut.data.model.vector";
import { Column } from "java:jakarta.persistence";
import type { long } from "micronaut";

// tag::entity[]
@MappedEntity
@Searchable({ language: "english" }) // <1>
export class Book {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        @SearchField({ weight: SearchWeight.HIGH, fuzzy: true }) // <2>
        readonly title: string,
        @SearchField // <3>
        readonly description: string,
        readonly author: string,
        @Column({ length: 3 })
        readonly embedding: Vector | null = null
    ) {
    }
}
// end::entity[]
