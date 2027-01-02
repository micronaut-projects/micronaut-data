import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int, long } from "micronaut";
import { Author } from "./Author";

@Serdeable
@MappedEntity
export class Book {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        readonly title: string,
        readonly pages: int,
        @Relation(Relation.Kind.MANY_TO_ONE) readonly author: Author
    ) {
    }
}
