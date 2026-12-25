import { Serdeable } from "java:io.micronaut.serde.annotation";

export enum PetType {
    DOG = "DOG",
    CAT = "CAT",
    HAMSTER = "HAMSTER"
}

@Serdeable
export class Pet {
    constructor(public givenName: string, public type: PetType) {
    }
}
