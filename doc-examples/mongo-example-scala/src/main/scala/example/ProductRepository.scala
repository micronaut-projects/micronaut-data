package example

import io.micronaut.data.annotation.Join
import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.CrudRepository
import org.bson.types.ObjectId

// tag::join[]
@MongoRepository
trait ProductRepository extends CrudRepository[Product, ObjectId]:

  @Join("manufacturer") // <1>
  def list(): List[Product]
// end::join[]
