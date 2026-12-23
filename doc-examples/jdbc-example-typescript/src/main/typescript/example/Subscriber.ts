import { Id, MappedEntity, Sharded } from "java:io.micronaut.data.annotation";

// tag::root[]
@Sharded({ tablespaceSet: "TS_SUBSCRIBERS" }) // <1>
@MappedEntity
export class Subscriber {
    constructor(
        @Id readonly subscriberId: string, // <2>
        readonly name: string
    ) {
    }
}
// end::root[]
