import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import type { long } from "micronaut";
import { Seat } from "./Seat";

export interface SeatRepository extends CrudRepository<Seat, long> {
}

@JdbcRepository({ dialect: Dialect.ORACLE })
export abstract class SeatRepository {
}
