package example

import io.micronaut.data.annotation.{Id, MappedEntity, Sharded}

// tag::root[]
@Sharded(tablespaceSet = "TS_SUBSCRIBERS") // <1>
@MappedEntity
case class Subscriber(
  @Id subscriberId: String, // <2>
  name: String
)
// end::root[]
