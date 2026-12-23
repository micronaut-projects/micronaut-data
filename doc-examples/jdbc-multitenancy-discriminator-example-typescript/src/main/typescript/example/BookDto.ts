import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

@Serdeable
export class BookDto {
    constructor(
        readonly id: string,
        readonly title: string,
        readonly pages: int
    ) {
    }
}
