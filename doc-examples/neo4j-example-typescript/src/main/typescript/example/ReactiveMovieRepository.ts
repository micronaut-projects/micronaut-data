// tag::repository[]
import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { ReactorCrudRepository } from "java:io.micronaut.data.repository.reactive";
import { Flux } from "java:reactor.core.publisher";
import type { int } from "micronaut";
import { Movie } from "./Movie";

export interface ReactiveMovieRepository extends ReactorCrudRepository<Movie, string> { // <1>
}

@Neo4jRepository
export abstract class ReactiveMovieRepository {
    abstract findByReleasedGreaterThan(year: int): Flux<Movie>; // <2>
}
// end::repository[]
