import { EmbeddedId, MappedEntity, Sharded } from "java:io.micronaut.data.annotation";
import { Subscriber } from "./Subscriber";
import { SubscriptionId } from "./SubscriptionId";

// tag::child[]
@Sharded({ parent: Subscriber, tablespaceSet: "TS_SUBSCRIBERS" }) // <1>
@MappedEntity
export class Subscription {
    constructor(
        @EmbeddedId readonly id: SubscriptionId, // <2>
        readonly plan: string
    ) {
    }
}
// end::child[]
