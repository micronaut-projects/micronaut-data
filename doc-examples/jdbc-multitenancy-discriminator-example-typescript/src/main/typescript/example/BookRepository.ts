import { WithoutTenantId } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Book } from "./Book";

export interface BookRepository extends CrudRepository<Book, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class BookRepository {
    @WithoutTenantId
    findAll$WithoutTenancy(): Promise<Book[]> {
        return provided();
    }
}
