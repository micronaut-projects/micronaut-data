import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { ObjectId } from "java:org.bson.types";
import type { int } from "micronaut";

@MappedEntity
export class Person {
    @Id
    @GeneratedValue
    id: ObjectId | null = null;

    constructor(
        public name: string,
        public age: int,
        public interests: string[] = []
    ) {
    }
}
