// tag::pet[]
import { Id } from "java:io.micronaut.data.annotation";
import { DynamicAttributes, DynamicRelationships, Node } from "java:io.micronaut.data.graph.annotation";

@Node
export class Pet {
    @DynamicAttributes // <2>
    attributes: Record<string, any> = {};

    constructor(@Id readonly name: string) {
    }
    // end::pet[]

    // tag::relationships[]
    @DynamicRelationships // <1>
    related: Record<string, any[]> = {};
    // end::relationships[]
// tag::pet[]
}
// end::pet[]
