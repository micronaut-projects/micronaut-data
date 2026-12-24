import { PathLimit } from "java:io.micronaut.data.graph.annotation";
import { OracleGraphR2dbcRepository } from "java:io.micronaut.data.oracle.graph.r2dbc.annotation";
import { ReactorCrudRepository } from "java:io.micronaut.data.repository.reactive";
import { BigDecimal } from "java:java.math";
import { Flux, Mono } from "java:reactor.core.publisher";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Account } from "./Account";

// tag::repository[]
export interface BankGraph extends ReactorCrudRepository<Account, long> { // <2>
}

@OracleGraphR2dbcRepository({ graph: "bank_graph" }) // <1>
export abstract class BankGraph {
    abstract findByTransfersAmountGreaterThan(amount: BigDecimal): Flux<Account>; // <3>

    @PathLimit(3)
    existsPathByTransfers(from: long, to: long): Mono<boolean> {
        return provided();
    }
}
// end::repository[]
