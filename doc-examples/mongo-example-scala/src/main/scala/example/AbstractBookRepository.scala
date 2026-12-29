package example

import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.CrudRepository
import org.bson.types.ObjectId

@MongoRepository
abstract class AbstractBookRepository extends CrudRepository[Book, ObjectId]:

  def findByTitle(title: String): List[Book]
