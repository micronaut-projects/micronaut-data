import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { Searchable, SearchField, SearchWeight } from "java:io.micronaut.data.annotation.search";

// tag::entity[]
@MappedEntity("books")
@Searchable({ language: "english" }) // <1>
export class Book {
    @Id
    @GeneratedValue
    id: string | null = null;

    constructor(
        @SearchField({ weight: SearchWeight.HIGH }) // <2>
        readonly title: string,
        @SearchField // <3>
        readonly description: string,
        readonly author: string
    ) {
    }
}
// end::entity[]
