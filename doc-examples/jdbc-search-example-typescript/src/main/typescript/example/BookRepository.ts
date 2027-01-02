import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { SearchResults } from "java:io.micronaut.data.model.search";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { Score } from "java:io.micronaut.data.model.vector.search";
import { CrudRepository, SearchRepository } from "java:io.micronaut.data.repository";
import type { long } from "micronaut";
import { Book } from "./Book";

// tag::repository[]
export interface BookRepository extends CrudRepository<Book, long>, SearchRepository<Book, long> { // <1>
}

@JdbcRepository({ dialect: Dialect.POSTGRES })
export abstract class BookRepository {
    abstract findByTitleSearch(query: string): Promise<Book[]>; // <2>

    abstract searchByTitleSearchAll(query: string): Promise<SearchResults<Book>>; // <3>

    abstract findByDescriptionSearchPhrase(query: string): Promise<Book[]>; // <4>

    abstract findByTitleSearchPrefix(query: string): Promise<Book[]>; // <5>

    abstract findBySearchAndAuthor(query: string, author: string): Promise<Book[]>; // <6>

    abstract searchByTitleSearch(query: string, minScore: Score): Promise<SearchResults<Book>>; // <7>

    abstract findByTitleSearchFuzzy(query: string): Promise<Book[]>; // <8>
}
// end::repository[]
