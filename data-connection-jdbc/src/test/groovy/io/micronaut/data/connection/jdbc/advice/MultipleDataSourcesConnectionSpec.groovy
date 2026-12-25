package io.micronaut.data.connection.jdbc.advice

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Primary
import io.micronaut.context.annotation.Requires
import io.micronaut.core.type.Argument
import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.connection.ConnectionOperations
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.qualifiers.Qualifiers
import jakarta.inject.Named
import jakarta.inject.Singleton
import spock.lang.Specification

import javax.sql.DataSource
import java.sql.Connection

class MultipleDataSourcesConnectionSpec extends Specification {

    void "each data source uses its own connection with a #kind factory data source next to the configured '#configured'"() {
        given:
        ApplicationContext context = run(kind, configured)
        Map<String, DataSource> dataSources = context.getBeanDefinitions(DataSource)
                .collectEntries { BeanDefinition<DataSource> definition ->
                    DataSource dataSource = context.getBean(definition)
                    [databaseOf(DelegatingDataSource.unwrapDataSource(dataSource)), dataSource]
                }

        expect:
        dataSources.keySet() == ['CONFIGURED', 'FACTORY'] as Set

        when: "the connections of both data sources are open"
        Map<String, String> databases = withAllConnections(context) {
            dataSources.collectEntries { database, dataSource -> [database, databaseOf(dataSource)] }
        }

        then: "each data source returns the connection to its own database"
        databases == [CONFIGURED: 'CONFIGURED', FACTORY: 'FACTORY']

        cleanup:
        context.close()

        where:
        [kind, configured] << setups()
    }

    void "each connection bean uses its own data source with a #kind factory data source next to the configured '#configured'"() {
        given:
        ApplicationContext context = run(kind, configured)

        when:
        List<Connection> connections = context.getBeanDefinitions(ContextualConnection)
                .collect { BeanDefinition<ContextualConnection> definition -> context.getBean(definition) }
        List<String> databases = withAllConnections(context) { connections.collect { it.catalog } }

        then:
        databases.sort() == ['CONFIGURED', 'FACTORY']

        when: "the connection beans are looked up by name"
        Map<String, String> databasesByName = withAllConnections(context) {
            [configured, 'reports'].findAll { it != 'reports' || kind.contains('named') }
                    .collectEntries { [it, context.getBean(ContextualConnection, Qualifiers.byName(it)).catalog] }
        }

        then:
        databasesByName[configured] == 'CONFIGURED'
        !kind.contains('named') || databasesByName['reports'] == 'FACTORY'

        cleanup:
        context.close()

        where:
        [kind, configured] << setups()
    }

    void "the only data source uses its own connection when it is #kind"() {
        given:
        ApplicationContext context = run(kind, null)
        DataSource dataSource = context.getBean(DataSource)
        Connection connection = context.getBean(ContextualConnection)

        expect:
        withAllConnections(context) { [databaseOf(dataSource), connection.catalog] } == ['FACTORY', 'FACTORY']

        cleanup:
        context.close()

        where:
        kind << ['primary-named', 'primary', 'named', 'unqualified']
    }

    private static List<List<String>> setups() {
        [['primary-named', 'primary', 'named', 'unqualified'], ['default', 'other']].combinations()
    }

    private static ApplicationContext run(String kind, String configured) {
        Map<String, Object> properties = ['spec.name': 'MultipleDataSourcesConnectionSpec', 'factory.kind': kind]
        if (configured != null) {
            properties.putAll([
                    ("datasources.${configured}.url".toString())              : 'jdbc:h2:mem:configured;DB_CLOSE_DELAY=-1',
                    ("datasources.${configured}.driver-class-name".toString()): 'org.h2.Driver',
                    ("datasources.${configured}.username".toString())         : 'sa',
                    ("datasources.${configured}.password".toString())         : '',
                    ("datasources.${configured}.dialect".toString())          : 'H2'
            ])
        }
        ApplicationContext.run(properties)
    }

    private static String databaseOf(DataSource dataSource) {
        dataSource.connection.withCloseable { it.catalog }
    }

    private static <T> T withAllConnections(ApplicationContext context, Closure<T> callback) {
        Closure<T> nested = callback
        for (BeanDefinition<ConnectionOperations<Connection>> definition : context.getBeanDefinitions(Argument.of(ConnectionOperations, Connection))) {
            ConnectionOperations<Connection> operations = context.getBean(definition)
            Closure<T> inner = nested
            nested = { operations.execute(ConnectionDefinition.DEFAULT) { inner.call() } }
        }
        nested.call()
    }

    @Factory
    @Requires(property = 'spec.name', value = 'MultipleDataSourcesConnectionSpec')
    static class DataSourceFactory {

        @Singleton
        @Primary
        @Named('reports')
        @Requires(property = 'factory.kind', value = 'primary-named')
        DataSource primaryNamed() {
            create()
        }

        @Singleton
        @Primary
        @Requires(property = 'factory.kind', value = 'primary')
        DataSource primary() {
            create()
        }

        @Singleton
        @Named('reports')
        @Requires(property = 'factory.kind', value = 'named')
        DataSource named() {
            create()
        }

        @Singleton
        @Requires(property = 'factory.kind', value = 'unqualified')
        DataSource unqualified() {
            create()
        }

        private static DataSource create() {
            // H2 is on the runtime class path only
            def dataSource = Class.forName('org.h2.jdbcx.JdbcDataSource').getDeclaredConstructor().newInstance()
            dataSource.setURL('jdbc:h2:mem:factory;DB_CLOSE_DELAY=-1')
            dataSource.setUser('sa')
            dataSource
        }
    }
}
