import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { Searchable, SearchField, SearchWeight } from "java:io.micronaut.data.annotation.search";
import { Vector } from "java:io.micronaut.data.model.vector";
import { MongoSearchIndex } from "java:io.micronaut.data.mongodb.annotation";
import { Column } from "java:jakarta.persistence";

// tag::entity[]
@MappedEntity
@Searchable({ language: "english" }) // <1>
@MongoSearchIndex({ name: "articles" }) // <2>
export class Article {
    @Id
    @GeneratedValue
    id: string | null = null;

    constructor(
        @SearchField({ weight: SearchWeight.HIGH }) // <3>
        readonly title: string,
        @SearchField
        readonly body: string,
        readonly author: string,
        @Column({ length: 3 }) // <4>
        readonly embedding: Vector | null = null
    ) {
    }
}
// end::entity[]
