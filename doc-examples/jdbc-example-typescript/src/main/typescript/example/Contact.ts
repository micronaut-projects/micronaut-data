import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { LocalDateTime } from "java:java.time";
import type { int, long } from "micronaut";

@MappedEntity({ value: "TBL_CONTACT", alias: "c" })
export class Contact {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(
        readonly name: string,
        readonly age: int,
        readonly active: boolean | null,
        readonly startDateTime: LocalDateTime
    ) {
    }
}
