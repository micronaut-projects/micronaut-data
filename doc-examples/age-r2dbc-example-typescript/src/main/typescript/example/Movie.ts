import { Id } from "java:io.micronaut.data.annotation";
import { Direction, Node, Relationship } from "java:io.micronaut.data.graph.annotation";
import type { int } from "micronaut";
import { Person } from "./Person";

// tag::movie[]
@Node
export class Movie {
    constructor(
        @Id readonly title: string,
        readonly released: int | null,
        @Relationship({ type: "DIRECTED", direction: Direction.INCOMING }) // <1>
        readonly directors: Person[]
    ) {
    }
}
// end::movie[]
