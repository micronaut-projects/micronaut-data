// tag::movie[]
import { Id, MappedProperty } from "java:io.micronaut.data.annotation";
import { Direction, Node, Relationship } from "java:io.micronaut.data.graph.annotation";
import type { int } from "micronaut";
import { Person } from "./Person";
import { Role } from "./Role";

@Node // <1>
export class Movie {
    @Relationship({ type: "ACTED_IN", direction: Direction.INCOMING }) // <4>
    roles: Role[] = [];

    @Relationship({ type: "DIRECTED", direction: Direction.INCOMING })
    directors: Person[] = [];

    constructor(
        @Id readonly title: string, // <2>
        @MappedProperty("tagline") readonly description: string | null, // <3>
        readonly released: int | null
    ) {
    }
}
// end::movie[]
