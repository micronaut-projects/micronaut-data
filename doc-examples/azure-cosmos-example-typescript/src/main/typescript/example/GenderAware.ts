import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
export class GenderAware {
    constructor(public gender: string) {
    }
}
