import { Embeddable, GeneratedValue, Id, JsonSubView, JsonView, MappedProperty } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { Address } from "./Address";

@Embeddable
// tag::record-example[]
@JsonSubView({ entity: Address, operations: [JsonView.Operation.UPDATE, JsonView.Operation.INSERT] })
export class AddressSubView {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    @MappedProperty("id")
    addressID: long | null = null;

    constructor(readonly street: string) {
    }
}
// end::record-example[]
