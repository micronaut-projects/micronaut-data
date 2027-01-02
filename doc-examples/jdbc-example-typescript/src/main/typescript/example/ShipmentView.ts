import { GeneratedValue, Id, JsonView, JsonViewField, JsonViewGenerated } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";
import { Shipment } from "./Shipment";

// tag::view[]
@JsonView({
    value: "EU_SHIPMENT_VIEW",
    entity: Shipment,
    where: "@.country IN ('FR', 'DE', 'IT')", // <1>
    hidden: ["weight", "rate"] // <2>
})
export class ShipmentView {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(
        readonly reference: string,
        readonly country: string,
        @JsonViewField({ updatable: false }) // <3>
        readonly trackingCode: string,
        @JsonViewGenerated({ path: "$.weight * $.rate" }) // <4>
        readonly cost: number | null,
        @JsonViewGenerated({ sql: "UPPER(@.reference)" }) // <5>
        readonly label: string | null
    ) {
    }
}
// end::view[]
