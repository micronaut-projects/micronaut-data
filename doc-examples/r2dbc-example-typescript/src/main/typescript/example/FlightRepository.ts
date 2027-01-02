import { Upsert } from "java:io.micronaut.data.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { R2dbcRepository } from "java:io.micronaut.data.r2dbc.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Flux, Mono } from "java:reactor.core.publisher";
import { provided } from "micronaut";
import { Flight } from "./Flight";

// tag::upsert-repository[]
export interface FlightRepository extends CrudRepository<Flight, string> {
}

@R2dbcRepository({ dialect: Dialect.POSTGRES })
export abstract class FlightRepository {
    @Upsert
    upsertMono(flight: Flight): Mono<Flight> {
        return provided();
    }

    @Upsert
    upsertFlux(flights: Flight[]): Flux<Flight> {
        return provided();
    }
}
// end::upsert-repository[]
