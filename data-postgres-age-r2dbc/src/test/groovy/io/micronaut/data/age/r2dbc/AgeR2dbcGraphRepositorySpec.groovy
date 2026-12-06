package io.micronaut.data.age.r2dbc

import io.micronaut.data.graph.tck.AbstractReactiveGraphRepositorySpec
import io.micronaut.test.extensions.spock.annotation.MicronautTest

@MicronautTest(transactional = false)
class AgeR2dbcGraphRepositorySpec extends AbstractReactiveGraphRepositorySpec {

    @Override
    boolean supportsPathResults() {
        // Paths are not read from AGE yet, see https://github.com/micronaut-projects/micronaut-data/issues/4300
        return false
    }

    @Override
    boolean supportsConnectedCriteria() {
        return false
    }
}
