package example

import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.CrudRepository

@MongoRepository
trait ProjectRepository extends CrudRepository[Project, ProjectId]
