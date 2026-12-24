import { SearchResults } from "java:io.micronaut.data.model.search";
import { Vector } from "java:io.micronaut.data.model.vector";
import { Score } from "java:io.micronaut.data.model.vector.search";
import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository, SearchRepository } from "java:io.micronaut.data.repository";
import { Article } from "./Article";

// tag::repository[]
export interface ArticleRepository extends CrudRepository<Article, string>, SearchRepository<Article, string> {
}

@MongoRepository
export abstract class ArticleRepository {
    abstract findByTitleSearch(query: string): Promise<Article[]>; // <1>

    abstract findByTitleSearchPrefix(query: string): Promise<Article[]>; // <2>

    abstract searchByBodySearchFuzzy(query: string): Promise<SearchResults<Article>>; // <3>

    abstract searchBySearch(query: string, minScore: Score): Promise<SearchResults<Article>>; // <4>

    abstract findBySearchAndAuthor(query: string, author: string): Promise<Article[]>; // <5>

    abstract searchByEmbeddingNear(embedding: Vector, maxDistance: Score): Promise<SearchResults<Article>>; // <6>
}
// end::repository[]
