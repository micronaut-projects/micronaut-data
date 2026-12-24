import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity({ value: "TBL_TEACHER", alias: "t" })
export class Teacher {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(public name: string) {
    }
}
