package example

import io.micronaut.data.annotation.{Id, Version}
import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.CrudRepository
import org.bson.types.ObjectId

// tag::studentRepository[]
@MongoRepository
trait StudentRepository extends CrudRepository[Student, ObjectId]:

  def update(@Id id: ObjectId, @Version version: Long, name: String): Unit

  def delete(@Id id: ObjectId, @Version version: Long): Unit
// end::studentRepository[]
