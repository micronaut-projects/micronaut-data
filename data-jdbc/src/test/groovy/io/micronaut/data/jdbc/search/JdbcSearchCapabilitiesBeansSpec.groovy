package io.micronaut.data.jdbc.search

import io.micronaut.context.ApplicationContext
import io.micronaut.context.BeanLocator
import io.micronaut.context.exceptions.NonUniqueBeanException
import io.micronaut.data.jdbc.config.DataJdbcConfiguration
import io.micronaut.data.model.runtime.RuntimeEntityRegistry

import javax.sql.DataSource
import java.util.concurrent.TimeUnit
import java.util.function.LongSupplier
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.TextSearchDialect
import io.micronaut.data.model.search.SearchCapability
import io.micronaut.data.runtime.search.SearchCapabilities
import io.micronaut.data.search.tck.entities.Book
import io.micronaut.inject.qualifiers.Qualifiers
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * Each datasource registers its own {@link SearchCapabilities}, injected by the datasource name.
 */
class JdbcSearchCapabilitiesBeansSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(datasource("default", "H2") + datasource("other", "ORACLE"))

    private static Map<String, Object> datasource(String name, String dialect) {
        def prefix = "datasources." + name
        return [
                (prefix + ".url")            : "jdbc:h2:mem:capabilities_${name};DB_CLOSE_ON_EXIT=FALSE".toString(),
                (prefix + ".dialect")        : dialect,
                (prefix + ".schema-generate"): "NONE",
                (prefix + ".username")       : "",
                (prefix + ".password")       : "",
                (prefix + ".driverClassName"): "org.h2.Driver",
        ] as Map<String, Object>
    }

    void "an unqualified SearchCapabilities is the bean of the default datasource, which is primary"() {
        expect:
        context.getBeansOfType(SearchCapabilities).size() == 2
        context.getBean(SearchCapabilities).is(context.getBean(SearchCapabilities, Qualifiers.byName("default")))
    }

    void "an unqualified SearchCapabilities is ambiguous with two datasources and none named default"() {
        given:
        def noDefault = ApplicationContext.run(datasource("first", "H2") + datasource("second", "ORACLE"))

        when:
        noDefault.getBean(SearchCapabilities)

        then:
        thrown(NonUniqueBeanException)

        cleanup:
        noDefault.close()
    }

    void "the SearchCapabilities of a datasource is injected by its name and answers by its dialect"() {
        expect:
        // the H2 database behind the Oracle dialect has no CTX_USER_INDEXES, so the highlight policy is not found
        context.getBean(SearchCapabilities, Qualifiers.byName("other")).getSearchCapabilities(Book) == TextSearchDialect.forDialect(Dialect.ORACLE).capabilities() - SearchCapability.HIGHLIGHT
        context.getBean(SearchCapabilities, Qualifiers.byName("default")).getSearchCapabilities(Book).isEmpty()
    }

    void "a missing capability is not checked on the database again until the recheck interval has passed"() {
        given: "the Oracle dialect over H2, whose highlight policy check fails"
        def dataSource = io.micronaut.data.connection.jdbc.advice.DelegatingDataSource.unwrapDataSource(context.getBean(DataSource, Qualifiers.byName("other")))
        int connections = 0
        def counting = [getConnection: { -> connections++; dataSource.getConnection() }] as DataSource
        def locator = Stub(BeanLocator) {
            getBean(DataSource, _) >> counting
        }
        long now = 0
        def operations = new JdbcSearchIndexOperations(context.getBean(DataJdbcConfiguration, Qualifiers.byName("other")), locator,
                context.getBean(RuntimeEntityRegistry), { -> now } as LongSupplier)

        when:
        def first = operations.getSearchCapabilities(Book)
        def second = operations.getSearchCapabilities(Book)

        then: "the second call answers from the cache"
        !first.contains(SearchCapability.HIGHLIGHT)
        second == first
        connections == 1

        when: "the interval passes"
        now += TimeUnit.SECONDS.toNanos(JdbcSearchIndexOperations.MISSING_CAPABILITY_RECHECK_SECONDS)
        operations.getSearchCapabilities(Book)

        then:
        connections == 2
    }

    void "a capability check that cannot reach the database fails instead of reporting the capability missing"() {
        given:
        def unreachable = [getConnection: { -> throw new java.sql.SQLTransientConnectionException("Connection is not available, request timed out", "08001") }] as DataSource
        def locator = Stub(BeanLocator) {
            getBean(DataSource, _) >> unreachable
        }
        def operations = new JdbcSearchIndexOperations(context.getBean(DataJdbcConfiguration, Qualifiers.byName("other")), locator,
                context.getBean(RuntimeEntityRegistry))

        when:
        operations.getSearchCapabilities(Book)

        then:
        def e = thrown(io.micronaut.data.exceptions.DataAccessException)
        e.message.contains("Cannot check the search capability HIGHLIGHT")

        when: "the database is reachable again, the failure was not remembered as a missing capability"
        def dataSource = io.micronaut.data.connection.jdbc.advice.DelegatingDataSource.unwrapDataSource(context.getBean(DataSource, Qualifiers.byName("other")))
        int connections = 0
        def counting = [getConnection: { -> connections++; dataSource.getConnection() }] as DataSource
        def reachable = new JdbcSearchIndexOperations(context.getBean(DataJdbcConfiguration, Qualifiers.byName("other")),
                Stub(BeanLocator) { getBean(DataSource, _) >> counting }, context.getBean(RuntimeEntityRegistry))
        reachable.getSearchCapabilities(Book)

        then:
        connections == 1
    }

    void "a capability check whose query fails for another reason than a missing view fails"() {
        given:
        def failing = [getConnection: { ->
            [prepareStatement: { String sql -> throw new java.sql.SQLException("I/O error", "08006") }, close: { -> }] as java.sql.Connection
        }] as DataSource
        def locator = Stub(BeanLocator) {
            getBean(DataSource, _) >> failing
        }
        def operations = new JdbcSearchIndexOperations(context.getBean(DataJdbcConfiguration, Qualifiers.byName("other")), locator,
                context.getBean(RuntimeEntityRegistry))

        when:
        operations.getSearchCapabilities(Book)

        then:
        thrown(io.micronaut.data.exceptions.DataAccessException)
    }

    void "a disabled datasource reports no capabilities and never reaches its database"() {
        given:
        def configuration = new DataJdbcConfiguration("disabled")
        configuration.setDialect(Dialect.ORACLE)
        configuration.setEnabled(false)
        def locator = Mock(BeanLocator)
        def operations = new JdbcSearchIndexOperations(configuration, locator, context.getBean(RuntimeEntityRegistry))

        when:
        def capabilities = operations.getSearchCapabilities(Book)
        def exists = operations.exists(Book)
        operations.create(Book)
        operations.sync(Book)
        operations.drop(Book)

        then:
        capabilities.isEmpty()
        !exists
        0 * locator._
    }
}
