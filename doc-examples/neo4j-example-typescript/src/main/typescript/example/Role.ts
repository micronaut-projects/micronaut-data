// tag::role[]
import { RelationshipId, RelationshipProperties, TargetNode } from "java:io.micronaut.data.graph.annotation";
import type { long } from "micronaut";
import { Person } from "./Person";

@RelationshipProperties // <1>
export class Role {
    @RelationshipId // <2>
    id: long | null = null;

    constructor(
        readonly roles: string[], // <3>
        @TargetNode readonly person: Person // <4>
    ) {
    }
}
// end::role[]
