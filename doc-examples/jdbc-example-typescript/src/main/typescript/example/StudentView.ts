import { GeneratedValue, Id, JsonView, Relation } from "java:io.micronaut.data.annotation";
import { JoinColumn } from "java:io.micronaut.data.annotation.sql";
import type { long } from "micronaut";
import { Student } from "./Student";
import { StudentScheduleSubView } from "./StudentScheduleSubView";

// tag::class-example[]
@JsonView({ entity: Student })
export class StudentView {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    @JoinColumn({ name: "id", referencedColumnName: "student_id" })
    @Relation(Relation.Kind.ONE_TO_MANY)
    schedule: StudentScheduleSubView[] = [];

    constructor(public name: string) {
    }
}
// end::class-example[]
