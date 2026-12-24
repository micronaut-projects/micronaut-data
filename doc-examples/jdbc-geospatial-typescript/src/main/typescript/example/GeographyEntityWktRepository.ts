import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import type { long } from "micronaut";
import { GeographyEntityWkt } from "./GeographyEntityWkt";

export interface GeographyEntityWktRepository extends CrudRepository<GeographyEntityWkt, long> {
}

@JdbcRepository({ dialect: Dialect.POSTGRES })
export abstract class GeographyEntityWktRepository {
}
