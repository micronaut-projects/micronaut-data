package example

import io.micronaut.configuration.hibernate.jpa.proxy.GenerateProxy
import jakarta.persistence.{Entity, GeneratedValue, Id}
import org.hibernate.annotations.BatchSize

@Entity
@GenerateProxy
@BatchSize(size = 10)
class Manufacturer:

  @Id
  @GeneratedValue
  var id: Long = 0

  var name: String = null
