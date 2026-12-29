package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Where}
import io.micronaut.data.model.naming.NamingStrategies

@MappedEntity(value = "users", namingStrategy = classOf[NamingStrategies.Raw])
@Where("@.userEnabled = true") // <1>
case class User(
  @GeneratedValue @Id id: Long = 0,
  userName: String,
  userEnabled: Boolean = true // <2>
)
