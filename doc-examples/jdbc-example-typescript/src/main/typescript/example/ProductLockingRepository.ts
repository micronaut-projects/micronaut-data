import { Join } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Product } from "./Product";

// tag::forUpdate[]
export interface ProductLockingRepository extends CrudRepository<Product, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class ProductLockingRepository {
    @Join("manufacturer")
    findByIdForUpdate(id: long): Promise<Product | null> {
        return provided();
    }

    @Join("manufacturer")
    findAllOrderByNameForUpdate(): Promise<Product[]> {
        return provided();
    }

    @Join("manufacturer")
    findByNameForUpdate(name: string): Promise<Product[]> {
        return provided();
    }
}
// end::forUpdate[]
