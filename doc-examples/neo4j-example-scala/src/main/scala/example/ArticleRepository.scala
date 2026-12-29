package example

import io.micronaut.data.neo4j.annotation.Neo4jRepository
import io.micronaut.data.repository.CrudRepository

@Neo4jRepository
trait ArticleRepository extends CrudRepository[Article, String]:

  def findByAuthor(author: String): List[Article]
