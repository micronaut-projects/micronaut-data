package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import org.bson.types.ObjectId

@MappedEntity("${mapping.custom.manufacturer}")
case class Manufacturer(name: String, @Id @GeneratedValue id: ObjectId = null)
