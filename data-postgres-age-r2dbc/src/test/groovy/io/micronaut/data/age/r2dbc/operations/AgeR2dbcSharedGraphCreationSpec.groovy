package io.micronaut.data.age.r2dbc.operations

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micronaut.context.ApplicationContext
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import org.slf4j.LoggerFactory
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.time.Duration

/**
 * Checks that concurrent first operations all find the graph, each creating it on its own connection when it does not
 * exist yet, so that a cancelled operation cannot take the creation of the others down with its connection.
 */
class AgeR2dbcSharedGraphCreationSpec extends Specification {

    private static final String GRAPH = "reactive_shared_creation"
    private static final Duration TIMEOUT = Duration.ofSeconds(30)

    void "concurrent first operations all find the graph, though some are cancelled"() {
        given:
        def context = ApplicationContext.run([
            'micronaut.data.age.graph'                    : GRAPH,
            'r2dbc.datasources.default.options.max-size'    : '8',
            'r2dbc.datasources.default.options.initial-size': '8'
        ])
        def connectionFactory = context.getBean(ConnectionFactory)
        withConnection(connectionFactory) { Connection connection ->
            execute(connection, "CREATE EXTENSION IF NOT EXISTS age").then(dropGraph(connection))
        }
        def operations = context.getBean(AgeR2dbcRepositoryOperations)
        def appender = new ListAppender<ILoggingEvent>()
        def logger = (Logger) LoggerFactory.getLogger(DefaultAgeReactorRepositoryOperations)
        def level = logger.level
        logger.level = Level.DEBUG
        appender.start()
        logger.addAppender(appender)

        when: "every other operation is cancelled as soon as it starts"
        List<Long> rows = Flux.range(0, 8)
            .flatMap({ int i ->
                def query = operations.reactive().executeQuery("RETURN 1 AS one", [:]).count()
                i % 2 == 0 ? query.timeout(Duration.ofMillis(1), Mono.just(-1L)) : query
            }, 8)
            .collectList()
            .block(TIMEOUT)

        then: "the operations that were not cancelled ran"
        rows.count { it == 1L } >= 4
        def creations = appender.list.count { it.formattedMessage == "Creating Apache AGE graph [" + GRAPH + "]" }
        creations >= 1 && creations <= 8
        withConnection(connectionFactory) { Connection connection -> graphExists(connection) }

        when: "the graph is known to exist"
        appender.list.clear()
        operations.reactive().executeQuery("RETURN 1 AS one", [:]).blockLast(TIMEOUT)

        then:
        appender.list.count { it.formattedMessage.startsWith("Creating Apache AGE graph") } == 0

        cleanup:
        logger?.detachAppender(appender)
        logger?.level = level
        if (connectionFactory != null) {
            withConnection(connectionFactory) { Connection connection -> dropGraph(connection) }
        }
        context?.close()
    }

    private static Mono<Boolean> graphExists(Connection connection) {
        Flux.from(connection.createStatement("SELECT 1 FROM ag_catalog.ag_graph WHERE name = '" + GRAPH + "'").execute())
            .flatMap { it.map { row, metadata -> true } }
            .collectList()
            .map { !it.empty }
    }

    private static Mono<Void> dropGraph(Connection connection) {
        graphExists(connection).flatMap { exists ->
            exists ? execute(connection, "SELECT ag_catalog.drop_graph('" + GRAPH + "', true)") : Mono.<Void>empty()
        }
    }

    private static Mono<Void> execute(Connection connection, String sql) {
        Flux.from(connection.createStatement(sql).execute()).concatMap { it.rowsUpdated }.then()
    }

    private static <T> T withConnection(ConnectionFactory connectionFactory, Closure<Mono<T>> work) {
        Mono.usingWhen(connectionFactory.create(), work, { Connection connection -> connection.close() }).block(TIMEOUT)
    }
}
