// tag::person[]
import { AutoPopulated, Id, Relation } from "java:io.micronaut.data.annotation";
import { Labels, Node, Relationship } from "java:io.micronaut.data.graph.annotation";
import { UUID } from "java:java.util";
import type { int } from "micronaut";

@Node
export class Person {
    @Id
    @AutoPopulated // <1>
    id: UUID | null = null;

    @Relationship("FOLLOWS") // <2>
    follows: Person[] = [];

    constructor(readonly name: string, readonly born: int | null) {
    }
    // end::person[]

    // tag::labels[]
    @Labels // <1>
    labels: Set<string> = new Set();
    // end::labels[]

    // tag::cascade[]
    @Relationship({ value: "KNOWS", cascade: Relation.Cascade.NONE }) // <1>
    knows: Person[] = [];
    // end::cascade[]
// tag::person[]
}
// end::person[]
