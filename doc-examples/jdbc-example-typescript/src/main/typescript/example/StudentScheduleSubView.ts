import { Id, JsonSubView, JsonView } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { StudentClass } from "./StudentClass";

// tag::class-example[]
@JsonSubView({ entity: StudentClass, operations: [JsonView.Operation.UPDATE, JsonView.Operation.INSERT] })
export class StudentScheduleSubView {
// end::class-example[]
    @Id
    id: long | null = null;
}
