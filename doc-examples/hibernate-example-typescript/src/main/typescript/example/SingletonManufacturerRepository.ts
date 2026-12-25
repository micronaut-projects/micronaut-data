import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Singleton } from "java:jakarta.inject";
import type { long } from "micronaut";
import { Manufacturer } from "./Manufacturer";

// tag::singleton[]
export interface SingletonManufacturerRepository extends CrudRepository<Manufacturer, long> {
}

@Singleton
@JdbcRepository({ dialect: Dialect.H2 })
export abstract class SingletonManufacturerRepository {
}
// end::singleton[]
