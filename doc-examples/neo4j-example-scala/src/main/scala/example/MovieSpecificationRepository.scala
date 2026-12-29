package example

import io.micronaut.data.neo4j.annotation.Neo4jRepository
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.repository.jpa.JpaSpecificationExecutor

// tag::repository[]
@Neo4jRepository
trait MovieSpecificationRepository extends CrudRepository[Movie, String], JpaSpecificationExecutor[Movie] // <1>
// end::repository[]
