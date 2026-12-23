import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { AsyncJpaSpecificationExecutor } from "java:io.micronaut.data.repository.jpa.async";
import type { long } from "micronaut";
import { Person } from "./Person";

// tag::repository[]
export interface PersonRepository extends CrudRepository<Person, long>, AsyncJpaSpecificationExecutor<Person> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class PersonRepository {
}
// end::repository[]
