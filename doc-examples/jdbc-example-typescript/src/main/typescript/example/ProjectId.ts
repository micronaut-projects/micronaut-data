import { Embeddable } from "java:io.micronaut.data.annotation";
import type { int } from "micronaut";

@Embeddable
export class ProjectId {
    constructor(readonly departmentId: int, readonly projectId: int) {
    }
}
