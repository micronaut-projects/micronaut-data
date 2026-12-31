import { RelationshipId, RelationshipProperties, TargetNode } from "java:io.micronaut.data.graph.annotation";
import { BigDecimal } from "java:java.math";
import type { long } from "micronaut";
import { Account } from "./Account";

// tag::transfer[]
@RelationshipProperties
export class Transfer {
    constructor(
        @RelationshipId readonly id: long | null,
        readonly amount: BigDecimal,
        @TargetNode readonly to: Account
    ) {
    }
}
// end::transfer[]
