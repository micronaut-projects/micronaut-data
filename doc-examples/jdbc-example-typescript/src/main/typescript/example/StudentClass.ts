import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity({ value: "TBL_STUDENT_CLASSES", alias: "sc" })
export class StudentClass {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    // the column that joins the class to its student
    constructor(public studentId: long) {
    }
}
