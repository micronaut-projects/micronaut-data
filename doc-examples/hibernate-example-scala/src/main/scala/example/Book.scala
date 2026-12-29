package example

import io.micronaut.serde.annotation.Serdeable
import jakarta.persistence.{Entity, GeneratedValue, Id}

@Serdeable
@Entity
class Book(var title: String, var pages: Int):

  @Id
  @GeneratedValue
  var id: Long = 0

  // JPA needs a constructor without parameters
  def this() = this(null, 0)
