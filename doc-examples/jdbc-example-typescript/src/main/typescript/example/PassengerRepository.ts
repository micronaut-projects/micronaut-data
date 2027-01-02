import { Upsert } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Passenger } from "./Passenger";

// tag::upsert-repository[]
export interface PassengerRepository extends CrudRepository<Passenger, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class PassengerRepository {
    @Upsert({ conflictsOn: "email" })
    upsertByEmail(passenger: Passenger): Promise<Passenger> {
        return provided();
    }

    @Upsert({ conflictsOn: "email" })
    upsertAllByEmail(passengers: Passenger[]): Promise<Passenger[]> {
        return provided();
    }
}
// end::upsert-repository[]
