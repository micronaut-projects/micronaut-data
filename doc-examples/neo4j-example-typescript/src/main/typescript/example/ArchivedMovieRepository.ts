import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Movie } from "./Movie";

// tag::repository[]
export interface ArchivedMovieRepository extends CrudRepository<Movie, string> {
}

@Neo4jRepository("archive") // <1>
export abstract class ArchivedMovieRepository {
}
// end::repository[]
