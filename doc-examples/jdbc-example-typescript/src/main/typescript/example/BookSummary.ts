import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

@Serdeable
export class BookSummary {
    constructor(readonly title: string, readonly pages: int) {
    }
}
