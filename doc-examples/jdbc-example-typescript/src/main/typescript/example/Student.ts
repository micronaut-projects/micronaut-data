import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity({ value: "TBL_STUDENT", alias: "s" })
export class Student {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(public name: string) {
    }
}
