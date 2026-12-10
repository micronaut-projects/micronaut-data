package io.micronaut.data.neo4j

import io.micronaut.data.graph.tck.AbstractReactiveGraphRepositorySpec
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider

@MicronautTest(transactional = false)
class Neo4jReactiveGraphRepositorySpec extends AbstractReactiveGraphRepositorySpec implements TestPropertyProvider {

    @Override
    Map<String, String> getProperties() {
        return ['neo4j.uri': EmbeddedNeo4j.boltUri()]
    }
}
