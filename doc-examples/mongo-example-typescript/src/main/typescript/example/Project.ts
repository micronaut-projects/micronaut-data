import { EmbeddedId, MappedEntity } from "java:io.micronaut.data.annotation";
import { ProjectId } from "./ProjectId";

@MappedEntity
export class Project {
    constructor(@EmbeddedId public projectId: ProjectId, public name: string) {
    }
}
