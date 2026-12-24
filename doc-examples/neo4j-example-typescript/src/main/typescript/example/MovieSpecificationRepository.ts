import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { AsyncJpaSpecificationExecutor } from "java:io.micronaut.data.repository.jpa.async";
import { Movie } from "./Movie";

// tag::repository[]
type MovieQueries = AsyncJpaSpecificationExecutor<Movie> & CrudRepository<Movie, string>;

export interface MovieSpecificationRepository extends MovieQueries { // <1>
}

@Neo4jRepository
export abstract class MovieSpecificationRepository {
}
// end::repository[]
