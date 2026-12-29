package example

import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.GenericRepository
import org.bson.types.ObjectId

@MongoRepository
trait ManufacturerRepository extends GenericRepository[Manufacturer, ObjectId]:

  def findByName(name: String): Manufacturer

  def save(name: String): Manufacturer
