import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity
export class Manufacturer {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(public name: string) {
    }
}
