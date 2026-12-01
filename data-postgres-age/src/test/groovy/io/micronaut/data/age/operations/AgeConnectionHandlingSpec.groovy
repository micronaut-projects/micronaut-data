package io.micronaut.data.age.operations

import com.zaxxer.hikari.HikariDataSource
import io.micronaut.context.annotation.Property
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.graph.model.query.builder.AgeStatements
import io.micronaut.data.graph.runtime.GraphSession
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import javax.sql.DataSource
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.function.Function

/**
 * How the JDBC operations treat the connections they are handed: the transactions they run, the pool proxies they
 * see through, the search path they set and how often they prepare a connection.
 */
@MicronautTest(transactional = false)
@Property(name = "micronaut.data.age.graph", value = "connection_handling")
class AgeConnectionHandlingSpec extends Specification {

    private static final String GRAPH = "connection_handling"

    @Inject
    DataSource dataSource

    @Inject
    AgeRepositoryOperations operations

    void setup() {
        withConnection { Connection connection ->
            connection.createStatement().withCloseable { it.execute("CREATE EXTENSION IF NOT EXISTS age") }
            DefaultAgeRepositoryOperations.createGraph(connection, GRAPH)
        }
        operations.executeQuery("MATCH (n:Probe) DETACH DELETE n", [:])
    }

    void "a write that fails with an error rolls back rather than commit when auto-commit is restored"() {
        when: "the write runs in the transaction the operations begin by turning auto-commit off"
        withConnection { Connection connection ->
            connection.autoCommit = false
            ((DefaultAgeRepositoryOperations) operations).commitOrRollback(connection, GRAPH, { GraphSession session ->
                session.run(AgeStatements.wrap("CREATE (n:Probe {name: 'partial'})"), [:])
                throw new AssertionError("boom")
            } as Function)
        }

        then:
        def e = thrown(AssertionError)
        e.message == "boom"
        probes() == 0
    }

    void "a failure to restore auto-commit does not hide the failure of the work"() {
        when:
        withConnection { Connection connection ->
            Connection failing = proxy(connection) { Connection target, Method method, Object[] args ->
                if (method.name == "setAutoCommit" && args[0] == true) {
                    throw new SQLException("cannot restore")
                }
                method.invoke(target, args)
            }
            connection.autoCommit = false
            try {
                ((DefaultAgeRepositoryOperations) operations).commitOrRollback(failing, GRAPH, { GraphSession session ->
                    throw new IllegalStateException("work failed")
                } as Function)
            } finally {
                connection.autoCommit = true
            }
        }

        then:
        def e = thrown(IllegalStateException)
        e.message == "work failed"
        e.suppressed*.message == ["cannot restore"]
    }

    void "the connection of the driver is found behind a pool proxy, whatever the proxy answers for Connection"() {
        given:
        Class<?> pgConnection = Class.forName("org.postgresql.PGConnection")

        expect:
        withConnection { Connection connection ->
            def physical = connection.unwrap(pgConnection)
            // A pool such as DBCP answers an unwrap to Connection with its own proxy
            def selfUnwrapping = proxy(connection) { Connection target, Method method, Object[] args ->
                if (method.name == "unwrap" && args[0] == Connection) {
                    return null
                }
                method.invoke(target, args)
            }
            DefaultAgeRepositoryOperations.physicalConnection(connection).is(physical) &&
                DefaultAgeRepositoryOperations.physicalConnection(selfUnwrapping).is(physical)
        }
    }

    void "the AGE catalog is put on an empty search path, and is not taken for a schema with a longer name"() {
        expect:
        withConnection { Connection connection ->
            connection.createStatement().withCloseable { statement ->
                statement.execute("CREATE SCHEMA IF NOT EXISTS not_ag_catalog")
                statement.execute(setPath)
                2.times { statement.execute(DefaultAgeRepositoryOperations.SEARCH_PATH) }
                def resultSet = statement.executeQuery("SHOW search_path")
                resultSet.next()
                String path = resultSet.getString(1)
                statement.execute("SET search_path TO DEFAULT")
                path
            }
        } == expected

        where:
        setPath                                               | expected
        "SELECT set_config('search_path', '', false)"         | 'ag_catalog'
        'SET search_path = not_ag_catalog, public'            | 'not_ag_catalog, public, ag_catalog'
        'SET search_path = "$user", public, ag_catalog'       | '"$user", public, ag_catalog'
    }

    void "the connection is prepared once for the statements of an operation"() {
        given: "a connection outside the pool, on which AGE is loaded within the transaction, so each preparation would check the session"
        def pool = (HikariDataSource) DelegatingDataSource.unwrapDataSource(dataSource)
        int stateQueries = 0
        int results = DriverManager.getConnection(pool.jdbcUrl, pool.username, pool.password).withCloseable { Connection raw ->
            raw.autoCommit = false
            Connection counting = proxy(raw) { Connection target, Method method, Object[] args ->
                if (method.name == "prepareStatement" && (args[0] as String).contains("transaction_timestamp()::text THEN")) {
                    stateQueries++
                }
                method.invoke(target, args)
            }
            try {
                GraphSession session = ((DefaultAgeRepositoryOperations) operations).session(counting, GRAPH)
                (1..3).sum { session.run(AgeStatements.wrap("RETURN 1 AS one"), [:]).records().size() } as int
            } finally {
                raw.rollback()
                raw.autoCommit = true
            }
        }

        expect:
        results == 3
        stateQueries <= 1
    }

    private int probes() {
        operations.executeQuery("MATCH (n:Probe) RETURN count(n) AS count", [:])*.asMap()*.get('count')[0] as int
    }

    private <T> T withConnection(Closure<T> work) {
        DelegatingDataSource.unwrapDataSource(dataSource).connection.withCloseable(work)
    }

    private static Connection proxy(Connection target, Closure<Object> handler) {
        (Connection) Proxy.newProxyInstance(AgeConnectionHandlingSpec.classLoader, [Connection] as Class[], new InvocationHandler() {
            @Override
            Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                try {
                    return handler.call(target, method, args)
                } catch (InvocationTargetException e) {
                    throw e.cause
                }
            }
        })
    }
}
