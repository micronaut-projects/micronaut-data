package io.micronaut.data.age.r2dbc

import io.micronaut.context.ApplicationContext
import io.micronaut.data.age.r2dbc.features.Account
import io.micronaut.data.age.r2dbc.features.AccountRepository
import io.micronaut.data.age.r2dbc.features.ReportingAccountRepository
import io.micronaut.inject.qualifiers.Qualifiers
import io.r2dbc.spi.ConnectionFactory
import reactor.core.publisher.Flux
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * Checks that R2DBC repositories on separate connection factories write to the AGE graphs configured for them under
 * {@code micronaut.data.age.graphs.<name>}.
 */
class AgeR2dbcDataSourceGraphsSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context

    void setupSpec() {
        def database = ApplicationContext.run()
        Map<String, Object> properties
        try {
            def url = database.getRequiredProperty('r2dbc.datasources.default.url', String)
            def username = database.getRequiredProperty('r2dbc.datasources.default.username', String)
            def password = database.getRequiredProperty('r2dbc.datasources.default.password', String)
            properties = [
                'spec.name'                                 : 'AgeR2dbcDataSourceGraphsSpec',
                'r2dbc.datasources.reportingDb.url'         : url,
                'r2dbc.datasources.reportingDb.username'    : username,
                'r2dbc.datasources.reportingDb.password'    : password,
                'r2dbc.datasources.reportingDb.db-type'     : 'postgres',
                'r2dbc.datasources.reportingDb.dialect'     : 'POSTGRES',
                'micronaut.data.age.graph'                  : 'reactive_main_graph',
                'micronaut.data.age.graphs.reportingDb'     : 'reactive_reporting_graph'
            ]
        } finally {
            database.close()
        }
        context = ApplicationContext.run(properties)
        sql("CREATE EXTENSION IF NOT EXISTS age")
    }

    void cleanupSpec() {
        if (context != null) {
            dropGraph("reactive_main_graph")
            dropGraph("reactive_reporting_graph")
        }
    }

    void "each R2DBC connection factory writes to its own graph"() {
        given:
        def accounts = context.getBean(AccountRepository)
        def reportingAccounts = context.getBean(ReportingAccountRepository)

        when:
        accounts.save(new Account("main@example.com", "main")).block()
        reportingAccounts.save(new Account("reporting@example.com", "reporting")).block()

        then:
        accounts.findAll().map { it.email }.collectList().block() == ["main@example.com"]
        reportingAccounts.findAll().map { it.email }.collectList().block() == ["reporting@example.com"]
        count("reactive_main_graph") == 1L
        count("reactive_reporting_graph") == 1L
    }

    private long count(String graph) {
        ConnectionFactory connectionFactory = context.getBean(ConnectionFactory, Qualifiers.byName("default"))
        Flux.usingWhen(
            connectionFactory.create(),
            connection -> Flux.from(connection.createStatement("SELECT count(*) FROM \"" + graph + "\".\"Account\"").execute())
                .flatMap(result -> result.map((row, metadata) -> row.get(0, Long))),
            connection -> connection.close()
        ).blockFirst()
    }

    private void dropGraph(String graph) {
        sql("SELECT ag_catalog.drop_graph(name, true) FROM ag_catalog.ag_graph WHERE name = '" + graph + "'")
    }

    private void sql(String statement) {
        ConnectionFactory connectionFactory = context.getBean(ConnectionFactory, Qualifiers.byName("default"))
        Flux.usingWhen(
            connectionFactory.create(),
            connection -> Flux.from(connection.createStatement(statement).execute()).concatMap(result -> result.rowsUpdated),
            connection -> connection.close()
        ).blockLast()
    }
}
