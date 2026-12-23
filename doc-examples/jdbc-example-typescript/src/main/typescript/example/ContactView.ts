import { GeneratedValue, Id, JsonView } from "java:io.micronaut.data.annotation";
import { LocalDateTime } from "java:java.time";
import type { int, long } from "micronaut";
import { Contact } from "./Contact";

// tag::record-example[]
@JsonView({ value: "CONTACT_VIEW", alias: "cv", entity: Contact })
export class ContactView {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(
        readonly name: string,
        readonly age: int,
        readonly startDateTime: LocalDateTime,
        readonly active: boolean
    ) {
    }
}
// end::record-example[]
