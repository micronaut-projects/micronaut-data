import { AgeR2dbcRepository } from "java:io.micronaut.data.age.r2dbc.annotation";
import { ReactorCrudRepository } from "java:io.micronaut.data.repository.reactive";
import { Flux } from "java:reactor.core.publisher";
import type { int } from "micronaut";
import { Movie } from "./Movie";

// tag::repository[]
export interface MovieRepository extends ReactorCrudRepository<Movie, string> { // <2>
}

@AgeR2dbcRepository // <1>
export abstract class MovieRepository {
    abstract findByDirectorsName(name: string): Flux<Movie>; // <3>

    abstract findByReleasedGreaterThanOrderByReleased(year: int): Flux<Movie>;
}
// end::repository[]
