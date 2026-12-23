import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { long } from "micronaut";

@Serdeable
@MappedEntity
export class Author {
    @GeneratedValue
    @Id
    id: long | null = null;

    constructor(readonly name: string) {
    }
}
