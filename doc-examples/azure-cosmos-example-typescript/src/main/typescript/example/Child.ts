import { Relation } from "java:io.micronaut.data.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";
import { Pet } from "./Pet";

@Serdeable
export class Child {
    @Relation(Relation.Kind.ONE_TO_MANY)
    pets: Pet[] = [];

    constructor(
        public firstName: string,
        public gender: string,
        public grade: int
    ) {
    }
}
