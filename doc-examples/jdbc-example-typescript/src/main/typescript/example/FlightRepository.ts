import { Upsert } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import { Flight } from "./Flight";

// tag::upsert-repository[]
export interface FlightRepository extends CrudRepository<Flight, string> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class FlightRepository {
    abstract upsert(flight: Flight): Promise<void>;

    abstract upsertAll(flights: Flight[]): Promise<void>;

    @Upsert
    put(flight: Flight): Promise<void> {
        return provided();
    }

    @Upsert
    putAll(flights: Flight[]): Promise<void> {
        return provided();
    }
}
// end::upsert-repository[]
