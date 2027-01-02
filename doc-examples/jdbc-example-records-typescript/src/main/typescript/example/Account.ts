import { GeneratedValue, Id, MappedEntity, Reservable } from "java:io.micronaut.data.annotation";
import { PositiveOrZero } from "java:jakarta.validation.constraints";
import type { long } from "micronaut";

// tag::reservable[]
@MappedEntity("account")
export class Account {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        readonly name: string,
        @Reservable @PositiveOrZero readonly balance: long
    ) {
    }
}
// end::reservable[]
