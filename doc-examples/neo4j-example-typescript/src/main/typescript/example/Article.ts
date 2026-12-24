// tag::article[]
import { Id, Index, Version } from "java:io.micronaut.data.annotation";
import { Node } from "java:io.micronaut.data.graph.annotation";
import type { long } from "micronaut";

@Node
@Index({ columns: "author" }) // <1>
export class Article {
    @Version // <3>
    version: long | null = null;

    constructor(
        @Id readonly slug: string, // <2>
        public title: string,
        readonly author: string
    ) {
    }
}
// end::article[]
