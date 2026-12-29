package example

import io.micronaut.data.annotation.{EmbeddedId, MappedEntity, Sharded}

// tag::child[]
@Sharded(parent = classOf[Subscriber], tablespaceSet = "TS_SUBSCRIBERS") // <1>
@MappedEntity
case class Subscription(
  @EmbeddedId id: SubscriptionId, // <2>
  plan: String
)
// end::child[]
