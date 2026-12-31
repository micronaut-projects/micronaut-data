import { Query } from "java:io.micronaut.data.annotation";
import { PathLimit } from "java:io.micronaut.data.graph.annotation";
import { OracleGraphRepository } from "java:io.micronaut.data.oracle.graph.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { BigDecimal } from "java:java.math";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Account } from "./Account";
import { TransferView } from "./TransferView";

// tag::repository[]
export interface BankGraph extends CrudRepository<Account, long> { // <2>
}

@OracleGraphRepository({ graph: "bank_graph" }) // <1>
export abstract class BankGraph {
    abstract findByNameStartsWithOrderByName(prefix: string): Promise<Account[]>;

    abstract findByTransfersAmountGreaterThan(amount: BigDecimal): Promise<Account[]>; // <3>

    @PathLimit(3) // <4>
    existsPathByTransfers(from: long, to: long): Promise<boolean> {
        return provided();
    }
    // end::repository[]

    // tag::query[]
    @Query(`
        SELECT * FROM GRAPH_TABLE (bank_graph
          MATCH (a IS Account) -[t IS TRANSFERS]-> (b IS Account)
          WHERE t.amount > $amount
          COLUMNS (a.name AS "source", b.name AS "target", t.amount AS "amount"))
        ORDER BY "amount"
        `)
    largeTransfers(amount: BigDecimal): Promise<TransferView[]> {
        return provided();
    }
    // end::query[]
// tag::repository[]
}
// end::repository[]
