package example

import io.micronaut.data.cosmos.annotation.CosmosRepository
import io.micronaut.data.repository.CrudRepository

@CosmosRepository
abstract class AbstractBookRepository extends CrudRepository[Book, String]:

  def findByTitle(title: String): List[Book]
