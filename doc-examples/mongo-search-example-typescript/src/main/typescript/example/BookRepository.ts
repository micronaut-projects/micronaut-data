import { SearchResults } from "java:io.micronaut.data.model.search";
import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository, SearchRepository } from "java:io.micronaut.data.repository";
import { Book } from "./Book";

// tag::repository[]
export interface BookRepository extends CrudRepository<Book, string>, SearchRepository<Book, string> { // <1>
}

@MongoRepository
export abstract class BookRepository {
    abstract findByTitleSearch(query: string): Promise<Book[]>; // <2>

    abstract searchByTitleSearchAll(query: string): Promise<SearchResults<Book>>; // <3>

    abstract findByDescriptionSearchPhrase(query: string): Promise<Book[]>; // <4>

    abstract findBySearchAndAuthor(query: string, author: string): Promise<Book[]>; // <5>
}
// end::repository[]
