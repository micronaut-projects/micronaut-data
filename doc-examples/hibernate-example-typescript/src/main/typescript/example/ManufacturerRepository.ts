import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { GenericRepository } from "java:io.micronaut.data.repository";
import type { long } from "micronaut";
import { Manufacturer } from "./Manufacturer";

export interface ManufacturerRepository extends GenericRepository<Manufacturer, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class ManufacturerRepository {
    abstract findByName(name: string): Promise<Manufacturer | null>;

    abstract save(name: string): Promise<Manufacturer>;

    abstract deleteAll(): Promise<void>;
}
