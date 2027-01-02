import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity
export class Seat {
    @Id
    @GeneratedValue(GeneratedValue.Type.SEQUENCE)
    id: long | null = null;

    status: string | null = null;

    constructor(
        public flightId: string,
        public seatId: string,
        public customerId: string
    ) {
    }
}
