import { Id, Query } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Account } from "./Account";

// tag::reservable[]
export interface AccountRepository extends CrudRepository<Account, long> {
}

@JdbcRepository({ dialect: Dialect.ORACLE })
export abstract class AccountRepository {
    reserveIncrementBalance(@Id id: long, balance: long): Promise<int> {
        return provided();
    }
}
// end::reservable[]

// tag::reservable-raw-query[]
export interface AccountRawQueryRepository extends CrudRepository<Account, long> {
}

@JdbcRepository({ dialect: Dialect.ORACLE })
export abstract class AccountRawQueryRepository {
    @Query(`UPDATE "ACCOUNT" SET "BALANCE" = "BALANCE" + :amount WHERE "ID" = :id`)
    reserveBalance(id: long, amount: long): Promise<int> {
        return provided();
    }
}
// end::reservable-raw-query[]
