import { Join } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Product } from "./Product";

// tag::async[]
export interface ProductRepository extends CrudRepository<Product, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class ProductRepository {
    // end::async[]

    // tag::async[]
    @Join("manufacturer")
    findByNameContains(str: string): Promise<Product | null> {
        return provided();
    }

    abstract countByManufacturerName(name: string): Promise<long>;
    // end::async[]

    // tag::reactive[]
    @Join("manufacturer")
    queryByNameContains(str: string): AsyncIterable<Product> {
        return provided();
    }

    abstract countDistinctByManufacturerName(name: string): Promise<long>;
    // end::reactive[]
// tag::async[]
}
// end::async[]
