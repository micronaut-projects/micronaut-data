import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Transactional } from "java:io.micronaut.transaction.annotation";
import type { long } from "micronaut";
import { AccountBalance } from "./AccountBalance";

// tag::forUpdate[]
export interface AccountBalanceRepository extends CrudRepository<AccountBalance, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class AccountBalanceRepository {
    abstract findByIdForUpdate(id: long): Promise<AccountBalance>; // <1>

    @Transactional // <2>
    async addToBalance(id: long, amount: bigint): Promise<void> {
        const accountBalance = await this.findByIdForUpdate(id); // <3>
        accountBalance.balance += amount;
        await this.update(accountBalance); // <4>
    }
}
// end::forUpdate[]
