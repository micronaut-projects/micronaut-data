import { Embeddable, Id, JsonSubView, MappedProperty } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { Teacher } from "./Teacher";

@Embeddable
// tag::class-example[]
@JsonSubView({ entity: Teacher })
export class TeacherSubView {
    @Id
    @MappedProperty("id")
    teachID: long | null = null;

    @MappedProperty("name")
    teacher: string | null = null;
}
// end::class-example[]
