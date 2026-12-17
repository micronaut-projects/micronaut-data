package io.micronaut.data.age.r2dbc.operations

import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Inject
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

/**
 * The SQL the reactive operations run: the statement an error reports, and the search path they set.
 */
@MicronautTest(transactional = false)
class AgeR2dbcStatementSpec extends Specification {

    @Inject
    AgeR2dbcRepositoryOperations operations

    @Inject
    ConnectionFactory connectionFactory

    void "an error reports the statement that ran, with the parameter marker of R2DBC"() {
        when:
        operations.reactive().executeQuery('MATCH (n) WHERE n.title = $title RETURN n.missing(', [title: 'Speed']).blockLast()

        then:
        def e = thrown(DataAccessException)
        e.message.contains('$$, $1)')
        !e.message.contains('$$, ?)')
    }

    void "a query that holds \$\$ in a literal runs"() {
        expect:
        operations.reactive().executeQuery('RETURN \'$$10\' AS price, $title AS title', [title: 'Speed']).blockLast().asMap() ==
            [price: '$$10', title: 'Speed']
    }

    void "the AGE catalog is put on an empty search path, and is not taken for a schema with a longer name"() {
        expect:
        Flux.usingWhen(connectionFactory.create(), { Connection connection ->
            execute(connection, "CREATE SCHEMA IF NOT EXISTS not_ag_catalog")
                .then(execute(connection, setPath))
                .then(execute(connection, DefaultAgeReactorRepositoryOperations.SEARCH_PATH))
                .then(execute(connection, DefaultAgeReactorRepositoryOperations.SEARCH_PATH))
                .thenMany(Flux.from(connection.createStatement("SHOW search_path").execute())
                    .flatMap { it.map { row, metadata -> row.get(0, String) } })
        }, { Connection connection -> connection.close() }).blockLast() == expected

        where:
        setPath                                               | expected
        "SELECT set_config('search_path', '', false)"         | 'ag_catalog'
        'SET search_path = not_ag_catalog, public'            | 'not_ag_catalog, public, ag_catalog'
    }

    private static Mono<Void> execute(Connection connection, String sql) {
        Flux.from(connection.createStatement(sql).execute()).concatMap { it.rowsUpdated }.then()
    }
}
