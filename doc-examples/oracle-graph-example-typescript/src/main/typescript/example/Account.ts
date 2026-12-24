import { Id } from "java:io.micronaut.data.annotation";
import { Node, Relationship } from "java:io.micronaut.data.graph.annotation";
import type { long } from "micronaut";
import { Transfer } from "./Transfer";

// tag::account[]
@Node({ value: "accounts", labels: "Account" }) // <1>
export class Account {
    constructor(
        @Id readonly id: long, // <2>
        readonly name: string,
        @Relationship("TRANSFERS") readonly transfers: Transfer[] // <3>
    ) {
    }
}
// end::account[]
