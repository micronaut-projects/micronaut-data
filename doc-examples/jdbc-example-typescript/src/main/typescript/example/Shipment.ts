import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity({ value: "TBL_SHIPMENT", alias: "sh" })
export class Shipment {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(
        readonly reference: string,
        readonly country: string,
        readonly weight: number | null,
        readonly rate: number | null,
        readonly trackingCode: string
    ) {
    }
}
