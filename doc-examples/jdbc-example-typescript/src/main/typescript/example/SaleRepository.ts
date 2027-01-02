import { Join } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { JavaOptional, long } from "micronaut";
import { Quantity } from "./Quantity";
import { Sale } from "./Sale";

export interface SaleRepository extends CrudRepository<Sale, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class SaleRepository {
    @Join("product")
    @Join("product.manufacturer")
    findById(id: long): Promise<JavaOptional<Sale>> {
        return provided();
    }

    @Join("product")
    @Join("product.manufacturer")
    findByQuantity(quantity: Quantity): Promise<Sale | null> {
        return provided();
    }
}
