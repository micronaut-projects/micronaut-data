package io.micronaut.data.r2dbc.operations

import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils
import io.micronaut.data.model.query.builder.sql.Dialect
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.Result
import io.r2dbc.spi.Statement
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.util.function.BiFunction

class DefaultR2dbcSchemaHandlerSpec extends Specification {

    private final DefaultR2dbcSchemaHandler handler = new DefaultR2dbcSchemaHandler()

    void "renders schema names safely for every supported R2DBC dialect"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()
        connection.createStatement(_) >> statement
        statement.execute() >> Flux.just(result)
        result.getRowsUpdated() >> Flux.just(0L)

        when:
        Mono.from(handler.useSchema(connection, dialect, schema)).block()

        then:
        1 * connection.createStatement(expectedSql) >> statement
        1 * statement.execute() >> Flux.just(result)
        1 * result.getRowsUpdated() >> Flux.just(0L)

        where:
        dialect        | schema                                      | expectedSql
        Dialect.H2     | 'tenant-a'                                  | 'SET SCHEMA `tenant-a`;'
        Dialect.MYSQL  | 'tenant`a'                                  | 'USE `tenant``a`;'
        Dialect.POSTGRES | 'tenant_1'                                | "SET SCHEMA 'tenant_1';"
        Dialect.POSTGRES | 'tenant-a'                                | 'SET search_path TO "tenant-a";'
        Dialect.SQL_SERVER | 'tenant]a'                              | 'USE [tenant]]a];'
        Dialect.ORACLE | 'tenant-a'                                  | 'ALTER SESSION SET CURRENT_SCHEMA="TENANT-A"'
    }

    void "renders the injection payload as one identifier"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()
        connection.createStatement('SET SCHEMA `PUBLIC; CREATE TABLE PWNED(id int); --`;') >> statement
        statement.execute() >> Flux.just(result)
        result.getRowsUpdated() >> Flux.just(0L)

        when:
        Mono.from(handler.useSchema(connection, Dialect.H2, 'PUBLIC; CREATE TABLE PWNED(id int); --')).block()

        then:
        1 * connection.createStatement('SET SCHEMA `PUBLIC; CREATE TABLE PWNED(id int); --`;') >> statement
        1 * statement.execute() >> Flux.just(result)
        1 * result.getRowsUpdated() >> Flux.just(0L)
    }

    void "renders schema names safely when creating schemas"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()
        connection.createStatement(_) >> statement
        statement.execute() >> Flux.just(result)
        result.getRowsUpdated() >> Flux.just(0L)

        when:
        Mono.from(handler.createSchema(connection, dialect, 'tenant-a')).block()

        then:
        1 * connection.createStatement(expectedSql) >> statement
        1 * statement.execute() >> Flux.just(result)
        1 * result.getRowsUpdated() >> Flux.just(0L)

        where:
        dialect        | expectedSql
        Dialect.H2     | 'CREATE SCHEMA `tenant-a`;'
        Dialect.MYSQL  | 'CREATE SCHEMA `tenant-a`;'
        Dialect.POSTGRES | 'CREATE SCHEMA "tenant-a";'
        Dialect.SQL_SERVER | 'CREATE SCHEMA [tenant-a];'
        Dialect.ORACLE | SchemaNameUtils.oracleCreateSchemaStatement('tenant-a')
    }

    void "H2 does not execute an injected schema payload"() {
        given:
        ConnectionFactory connectionFactory = ConnectionFactories.get('r2dbc:h2:mem:///schema_handler_injection;DB_CLOSE_DELAY=10')
        Connection connection = Mono.from(connectionFactory.create()).block()
        Throwable error

        when:
        try {
            Mono.from(handler.useSchema(connection, Dialect.H2, 'PUBLIC; CREATE TABLE PWNED(id int); --')).block()
        } catch (Throwable throwable) {
            error = throwable
        }

        then:
        error != null
        def count = Mono.from(connection.createStatement("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'PWNED'").execute())
            .flatMap { result -> Mono.from(result.map({ row, metadata -> 1L } as BiFunction)).defaultIfEmpty(0L) }
            .block()
        count == 0L

        cleanup:
        if (connection != null) {
            Mono.from(connection.close()).block()
        }
    }

    void "H2 can use a schema requiring identifier quoting"() {
        given:
        ConnectionFactory connectionFactory = ConnectionFactories.get('r2dbc:h2:mem:///schema_handler_quoted;DB_CLOSE_DELAY=10')
        Connection connection = Mono.from(connectionFactory.create()).block()

        when:
        Mono.from(handler.createSchema(connection, Dialect.H2, 'tenant-a')).block()
        Mono.from(handler.useSchema(connection, Dialect.H2, 'tenant-a')).block()
        Mono.from(connection.createStatement('CREATE TABLE marker(id int)').execute()).block()

        then:
        def count = Mono.from(connection.createStatement("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_SCHEMA) = 'TENANT-A' AND TABLE_NAME = 'MARKER'").execute())
            .flatMap { result -> Mono.from(result.map({ row, metadata -> 1L } as BiFunction)).defaultIfEmpty(0L) }
            .block()
        count == 1L

        cleanup:
        if (connection != null) {
            Mono.from(connection.close()).block()
        }
    }

    void "restores the schema setting with the statement of each R2DBC dialect"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()

        when:
        Mono.from(handler.restoreSchemaSetting(connection, dialect, setting)).block()

        then:
        1 * connection.createStatement(expectedSql) >> statement
        1 * statement.execute() >> Flux.just(result)
        1 * result.getRowsUpdated() >> Flux.just(0L)

        where:
        dialect            | setting    | expectedSql
        Dialect.H2         | 'Tenant"A' | 'SET SCHEMA "Tenant""A"'
        Dialect.MYSQL      | 'tenant`a' | 'USE `tenant``a`'
        Dialect.SQL_SERVER | 'tenant]a' | 'USE [tenant]]a]'
        Dialect.ORACLE     | 'Tenant'   | 'ALTER SESSION SET CURRENT_SCHEMA="Tenant"'
    }

    void "restores the whole PostgreSQL search path as a bound value"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()

        when:
        Mono.from(handler.restoreSchemaSetting(connection, Dialect.POSTGRES, '"$user", public')).block()

        then:
        1 * connection.createStatement("SELECT set_config('search_path', \$1, false)") >> statement
        1 * statement.bind(0, '"$user", public') >> statement
        1 * statement.execute() >> Flux.just(result)
        1 * result.map(_ as BiFunction) >> Flux.just(1)
    }

    void "an invalid schema setting fails the restore with a data access exception"() {
        when:
        Mono.from(handler.restoreSchemaSetting(Mock(Connection), Dialect.H2, '')).block()

        then:
        io.micronaut.data.exceptions.DataAccessException e = thrown()
        e.message.contains('Invalid schema name')
    }

    void "reads the schema setting with the query of each R2DBC dialect"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()

        when:
        String setting = Mono.from(handler.readSchemaSetting(connection, dialect)).block()

        then:
        1 * connection.createStatement(expectedSql) >> statement
        1 * statement.execute() >> Flux.just(result)
        1 * result.map(_ as BiFunction) >> Flux.just(Optional.of('saved'))
        setting == 'saved'

        where:
        dialect            | expectedSql
        Dialect.H2         | 'SELECT SCHEMA()'
        Dialect.POSTGRES   | "SELECT current_setting('search_path')"
        Dialect.MYSQL      | 'SELECT DATABASE()'
        Dialect.SQL_SERVER | 'SELECT DB_NAME()'
        Dialect.ORACLE     | "SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL"
    }

    void "a schema setting that is absent fails the read, so that the connection isn't switched"() {
        given: "for example no database selected on MySQL"
        Connection connection = Mock()
        Statement statement = Mock()
        Result result = Mock()
        connection.createStatement(_) >> statement
        statement.execute() >> Flux.just(result)
        result.map(_ as BiFunction) >> Flux.fromIterable(rows)

        when:
        Mono.from(handler.readSchemaSetting(connection, Dialect.MYSQL)).block()

        then:
        io.micronaut.data.exceptions.DataAccessException e = thrown()
        e.message.contains('no current schema or database to switch back to')

        where:
        rows << [[Optional.empty()], []]
    }

    void "a dialect without a schema setting query reads nothing"() {
        expect:
        Mono.from(handler.readSchemaSetting(Mock(Connection), Dialect.ANSI)).block() == null
    }

    void "a handler that doesn't read the schema setting restores it with useSchema"() {
        given:
        List<String> used = []
        R2dbcSchemaHandler custom = new R2dbcSchemaHandler() {
            @Override
            org.reactivestreams.Publisher<Void> createSchema(Connection connection, Dialect dialect, String name) {
                Mono.empty()
            }

            @Override
            org.reactivestreams.Publisher<Void> useSchema(Connection connection, Dialect dialect, String name) {
                Mono.fromRunnable { used << name }
            }
        }

        expect:
        Mono.from(custom.readSchemaSetting(Mock(Connection), Dialect.H2)).block() == null

        when:
        Mono.from(custom.restoreSchemaSetting(Mock(Connection), Dialect.H2, 'tenant')).block()

        then:
        used == ['tenant']
    }
}
