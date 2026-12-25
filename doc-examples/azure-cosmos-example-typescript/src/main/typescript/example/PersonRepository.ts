import { CosmosRepository } from "java:io.micronaut.data.cosmos.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { AsyncJpaSpecificationExecutor } from "java:io.micronaut.data.repository.jpa.async";
import { Person } from "./Person";

// tag::repository[]
type PersonQueries = AsyncJpaSpecificationExecutor<Person> & CrudRepository<Person, string>;

export interface PersonRepository extends PersonQueries {
}

@CosmosRepository
export abstract class PersonRepository {
}
// end::repository[]
