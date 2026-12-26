package example

import io.micronaut.data.annotation.Where
import jakarta.persistence.{Entity, GeneratedValue, Id, Table}

@Entity(name = "Users")
@Table(name = "USERS")
@Where("@.enabled = true")
class User(var name: String):

  @GeneratedValue
  @Id
  var id: Long = 0

  var enabled: Boolean = true

  def this() = this(null)
