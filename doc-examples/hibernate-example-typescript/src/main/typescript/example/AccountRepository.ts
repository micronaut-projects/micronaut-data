import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Valid } from "java:jakarta.validation";
import { Min } from "java:jakarta.validation.constraints";
import { provided } from "micronaut";
import type { JavaOptional, long } from "micronaut";
import { Account } from "./Account";

export interface AccountRepository extends CrudRepository<Account, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class AccountRepository {
    save<S extends Account>(@Valid account: S): Promise<S> {
        return provided();
    }

    findById(@Min(0) id: long): Promise<JavaOptional<Account>> {
        return provided();
    }
}
