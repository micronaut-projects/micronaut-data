import { Duplicated, Id, MappedEntity } from "java:io.micronaut.data.annotation";

// tag::duplicated[]
@Duplicated({ tablespace: "PLANS_TSP" })
@MappedEntity
export class Plan {
    constructor(@Id readonly code: string, readonly name: string) {
    }
}
// end::duplicated[]
