import { GeneratedValue, Id, MappedEntity, Version } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

// tag::student[]
@MappedEntity
export class Student {
    @Id
    @GeneratedValue
    id: long | null = null;

    @Version
    version: long | null = null;
    // end::student[]

    constructor(public name: string) {
    }
}
