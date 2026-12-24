import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

// tag::dto[]
@Serdeable
export class MovieSummary {
    constructor(readonly title: string, readonly released: int | null) {
    }
}
// end::dto[]
