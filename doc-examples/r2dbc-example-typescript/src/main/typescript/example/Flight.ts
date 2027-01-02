import { Id, MappedEntity } from "java:io.micronaut.data.annotation";

@MappedEntity
export class Flight {
    constructor(
        @Id readonly number: string,
        public origin: string,
        public destination: string
    ) {
    }
}
