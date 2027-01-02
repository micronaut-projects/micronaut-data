import { Embeddable } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@Embeddable
export class SubscriptionId {
    constructor(readonly subscriberId: string, readonly subscriptionNo: long) {
    }
}
