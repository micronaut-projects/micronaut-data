import { SearchResults } from "java:io.micronaut.data.model.search";
import { ReactorCrudRepository, ReactorSearchRepository } from "java:io.micronaut.data.repository.reactive";
import { ElasticsearchRepository } from "java:io.micronaut.data.search.elasticsearch.annotation";
import { Flux, Mono } from "java:reactor.core.publisher";
import { Book } from "./Book";

// tag::reactive[]
export interface ReactiveBookRepository extends ReactorCrudRepository<Book, string>, ReactorSearchRepository<Book, string> { // <1>
}

@ElasticsearchRepository
export abstract class ReactiveBookRepository {
    abstract searchBySearch(query: string): Mono<SearchResults<Book>>; // <2>

    abstract findByTitleSearch(query: string): Flux<Book>; // <3>
}
// end::reactive[]
