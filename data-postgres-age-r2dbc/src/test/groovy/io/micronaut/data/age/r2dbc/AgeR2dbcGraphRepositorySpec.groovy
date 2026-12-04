package io.micronaut.data.age.r2dbc

import io.micronaut.data.graph.tck.AbstractReactiveGraphRepositorySpec
import io.micronaut.test.extensions.spock.annotation.MicronautTest

@MicronautTest(transactional = false)
class AgeR2dbcGraphRepositorySpec extends AbstractReactiveGraphRepositorySpec {

    @Override
    boolean supportsConnectedCriteria() {
        return false
    }
}
