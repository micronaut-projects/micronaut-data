import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity({ value: "TBL_ADDRESS", alias: "a" })
export class Address {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(readonly street: string, readonly city: string) {
    }
}
