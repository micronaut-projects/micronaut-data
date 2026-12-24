import { AgeRepository } from "java:io.micronaut.data.age.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import type { int } from "micronaut";
import { Movie } from "./Movie";

// tag::repository[]
export interface MovieRepository extends CrudRepository<Movie, string> { // <2>
}

@AgeRepository // <1>
export abstract class MovieRepository {
    abstract findByDirectorsName(name: string): Promise<Movie[]>; // <3>

    abstract findByReleasedGreaterThanOrderByReleased(year: int): Promise<Movie[]>;
}
// end::repository[]
