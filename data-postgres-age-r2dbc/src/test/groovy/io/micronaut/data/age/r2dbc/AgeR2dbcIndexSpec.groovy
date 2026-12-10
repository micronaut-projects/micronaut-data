package io.micronaut.data.age.r2dbc

import io.micronaut.context.annotation.Property
import io.micronaut.data.graph.tck.entities.Movie
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.transaction.reactive.ReactorReactiveTransactionOperations
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Inject
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

/**
 * The indexes of the entities of R2DBC repositories, created at startup in the configured graph and on the first use
 * of each tenant graph, as the JDBC repositories create them.
 */
@MicronautTest(transactional = false)
@Property(name = "micronaut.data.multi-tenancy.mode", value = "SCHEMA")
@Property(name = "micronaut.data.age.tenant-graph-prefix", value = "reactive_indexed_")
@Property(name = "micronaut.data.age.create-indexes", value = "true")
@Property(name = "micronaut.data.age.create-tenant-graphs", value = "true")
class AgeR2dbcIndexSpec extends Specification {

    private static final String INDEX = "Movie_title_unique"

    @Inject
    ReactiveMovieRepository movieRepository

    @Inject
    ConnectionFactory connectionFactory

    @Inject
    ReactorReactiveTransactionOperations<Connection> transactionOperations

    void cleanup() {
        StaticTenantResolver.tenant = null
    }

    void "the indexes of the entities are created in the configured graph at startup"() {
        expect:
        indexes("reactive_tck")[INDEX].startsWith("CREATE UNIQUE INDEX")
    }

    void "a tenant graph created on first use has the indexes of the entities"() {
        given:
        dropGraph("reactive_indexed_acme")
        StaticTenantResolver.tenant = "acme"

        when:
        movieRepository.save(new Movie("Speed", "Get ready for rush hour", 1994)).block()

        then:
        indexes("reactive_indexed_acme")[INDEX].startsWith("CREATE UNIQUE INDEX")
        movieRepository.findById("Speed").block().released == 1994
    }

    void "a tenant graph that exists before its first use gets the indexes, with a transaction"() {
        given: "a graph created by an earlier deployment, before the indexes"
        dropGraph("reactive_indexed_tx")
        sql("SELECT ag_catalog.create_graph('reactive_indexed_tx')")
        StaticTenantResolver.tenant = "tx"

        when: "the transaction rolls back"
        transactionOperations.withTransactionMono { status ->
            movieRepository.findAll().collectList()
                .then(movieRepository.findAll().collectList())
                .then(Mono.fromRunnable { status.setRollbackOnly() })
        }.block()

        then: "so do the indexes"
        !indexes("reactive_indexed_tx").containsKey(INDEX)

        when: "the graph is used again"
        movieRepository.findAll().collectList().block()

        then: "the first use was not taken for done"
        indexes("reactive_indexed_tx").containsKey(INDEX)
    }

    private Map<String, String> indexes(String graph) {
        Flux.usingWhen(
            connectionFactory.create(),
            connection -> Flux.from(connection.createStatement("SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = \$1").bind(0, graph).execute())
                .flatMap(result -> result.map((row, metadata) -> [row.get(0, String), row.get(1, String)])),
            connection -> connection.close()
        ).collectList().block().collectEntries()
    }

    private void dropGraph(String graph) {
        sql("SELECT ag_catalog.drop_graph(name, true) FROM ag_catalog.ag_graph WHERE name = '" + graph + "'")
    }

    private void sql(String sql) {
        Flux.usingWhen(
            connectionFactory.create(),
            connection -> Flux.from(connection.createStatement(sql).execute()).concatMap(result -> result.rowsUpdated),
            connection -> connection.close()
        ).blockLast()
    }
}
