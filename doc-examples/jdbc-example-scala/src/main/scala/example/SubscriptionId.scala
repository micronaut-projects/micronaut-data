package example

import io.micronaut.data.annotation.Embeddable

@Embeddable
case class SubscriptionId(subscriberId: String, subscriptionNo: Long)
