import { Embeddable } from "java:io.micronaut.data.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
@Embeddable
export class Address {
    constructor(
        public state: string,
        public county: string,
        public city: string
    ) {
    }
}
