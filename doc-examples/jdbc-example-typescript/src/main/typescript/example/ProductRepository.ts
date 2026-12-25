import { Join, Query } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Product } from "./Product";

// tag::join[]
export interface ProductRepository extends CrudRepository<Product, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class ProductRepository {
    @Join({ value: "manufacturer", type: Join.Type.FETCH }) // <1>
    list(): Promise<Product[]> {
        return provided();
    }
    // end::join[]

    // tag::native[]
    @Query(`
        SELECT *, m_.name as m_name, m_.id as m_id
        FROM product p
        INNER JOIN manufacturer m_ ON p.manufacturer_id = m_.id
        WHERE p.name like :name limit 5`)
    @Join({ value: "manufacturer", alias: "m_" })
    searchProducts(name: string): Promise<Product[]> {
        return provided();
    }
    // end::native[]

    @Join("manufacturer")
    findByName(name: string): Promise<Product | null> {
        return provided();
    }
// tag::join[]
}
// end::join[]
