import { Id } from "java:io.micronaut.data.annotation";
import { Node } from "java:io.micronaut.data.graph.annotation";
import type { int } from "micronaut";

// tag::person[]
@Node // <1>
export class Person {
    constructor(
        @Id readonly name: string, // <2>
        readonly born: int | null
    ) {
    }
}
// end::person[]
