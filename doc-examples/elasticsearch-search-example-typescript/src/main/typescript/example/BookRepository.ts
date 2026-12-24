import { Query } from "java:io.micronaut.data.annotation";
import { SearchResults } from "java:io.micronaut.data.model.search";
import { CrudRepository, SearchRepository } from "java:io.micronaut.data.repository";
import { ElasticsearchRepository } from "java:io.micronaut.data.search.elasticsearch.annotation";
import { provided } from "micronaut";
import { Book } from "./Book";

// tag::repository[]
export interface BookRepository extends CrudRepository<Book, string>, SearchRepository<Book, string> { // <1>
}

@ElasticsearchRepository
export abstract class BookRepository {
    abstract findByTitleSearch(query: string): Promise<Book[]>; // <2>

    abstract searchByTitleSearchAll(query: string): Promise<SearchResults<Book>>; // <3>

    abstract findByDescriptionSearchPhrase(query: string): Promise<Book[]>; // <4>

    abstract findByTitleSearchPrefix(query: string): Promise<Book[]>; // <5>

    abstract findBySearchAndAuthor(query: string, author: string): Promise<Book[]>; // <6>
    // end::repository[]

    // tag::native[]
    @Query('{"query": {"bool": {"must": {"match": {"title": ":title"}}, "filter": {"term": {"author": ":author"}}}}}')
    titleMatchesBy(title: string, author: string): Promise<SearchResults<Book>> {
        return provided();
    }
    // end::native[]
    // tag::repository[]
}
// end::repository[]
