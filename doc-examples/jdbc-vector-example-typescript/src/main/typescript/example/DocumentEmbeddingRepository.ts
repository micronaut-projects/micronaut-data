import { ApproximateSearch } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { Vector } from "java:io.micronaut.data.model.vector";
import { Score, ScoringFunction, SearchResults } from "java:io.micronaut.data.model.vector.search";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { DocumentEmbedding } from "./DocumentEmbedding";

export interface DocumentEmbeddingRepository extends CrudRepository<DocumentEmbedding, long> {
}

@JdbcRepository({ dialect: Dialect.ORACLE })
export abstract class DocumentEmbeddingRepository {
    // Example showing vector as a parameter
    abstract store(embedding: Vector): Promise<DocumentEmbedding>;

    abstract findTop2ByEmbeddingNear(vec: Vector, maxDistance: number): Promise<DocumentEmbedding[]>;

    abstract searchByEmbeddingNear(vector: Vector, maxDistance: Score,
                                   scoring: ScoringFunction): Promise<SearchResults<DocumentEmbedding>>;

    // tag::approximate[]
    @ApproximateSearch({ targetAccuracy: 90 })
    searchTop5ByEmbeddingNear(vector: Vector, maxDistance: number): Promise<SearchResults<DocumentEmbedding>> {
        return provided();
    }
    // end::approximate[]
}
