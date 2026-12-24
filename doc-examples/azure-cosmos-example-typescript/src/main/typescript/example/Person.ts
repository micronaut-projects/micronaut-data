import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { int } from "micronaut";

@MappedEntity
export class Person {
    @Id
    @GeneratedValue
    id: string | null = null;

    constructor(public name: string, public age: int) {
    }
}
