import { GeneratedValue, Id, MappedEntity, MappedProperty } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";

@MappedEntity
export class Person {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public name: string,
        public age: int,
        @MappedProperty({ value: "long_name_column_legacy_system", alias: "long_name" })
        public longName: string
    ) {
    }
}
