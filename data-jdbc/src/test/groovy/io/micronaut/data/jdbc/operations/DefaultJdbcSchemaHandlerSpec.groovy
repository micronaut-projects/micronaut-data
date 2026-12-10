package io.micronaut.data.jdbc.operations

import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.model.query.builder.sql.Dialect
import spock.lang.Specification

import java.sql.Connection
import java.sql.DriverManager
import java.sql.Statement

class DefaultJdbcSchemaHandlerSpec extends Specification {

    private final DefaultJdbcSchemaHandler handler = new DefaultJdbcSchemaHandler()

    void "renders schema names safely for every JDBC dialect"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        connection.createStatement() >> statement

        when:
        handler.useSchema(connection, dialect, schema)

        then:
        1 * statement.execute(expectedSql)
        1 * statement.close()

        where:
        dialect          | schema                                      | expectedSql
        Dialect.H2       | 'tenant-a'                                  | 'SET SCHEMA `tenant-a`;'
        Dialect.MYSQL    | 'tenant`a'                                  | 'USE `tenant``a`;'
        Dialect.SQL_SERVER | 'tenant]a'                                | 'USE [tenant]]a];'
        Dialect.ORACLE   | 'tenant-a'                                  | 'ALTER SESSION SET CURRENT_SCHEMA="TENANT-A"'
        Dialect.SQLITE   | 'PUBLIC; CREATE TABLE PWNED(id int); --'    | 'SET SCHEMA "PUBLIC; CREATE TABLE PWNED(id int); --";'
        Dialect.ANSI     | 'tenant_1'                                  | 'SET SCHEMA tenant_1;'
    }

    void "uses JDBC schema API for PostgreSQL"() {
        given:
        Connection connection = Mock()

        when:
        handler.useSchema(connection, Dialect.POSTGRES, 'PUBLIC; CREATE TABLE PWNED(id int); --')

        then:
        1 * connection.setSchema('PUBLIC; CREATE TABLE PWNED(id int); --')
        0 * connection.createStatement()
    }

    void "renders schema names safely when creating schemas"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        connection.createStatement() >> statement

        when:
        handler.createSchema(connection, dialect, 'tenant-a')

        then:
        1 * statement.execute(expectedSql)
        1 * statement.close()

        where:
        dialect          | expectedSql
        Dialect.H2       | 'CREATE SCHEMA `tenant-a`;'
        Dialect.MYSQL    | 'CREATE SCHEMA `tenant-a`;'
        Dialect.POSTGRES | 'CREATE SCHEMA "tenant-a";'
        Dialect.SQL_SERVER | 'CREATE SCHEMA [tenant-a];'
        Dialect.ORACLE   | SchemaNameUtils.oracleCreateSchemaStatement('tenant-a')
        Dialect.SQLITE   | 'CREATE SCHEMA "tenant-a";'
        Dialect.ANSI     | 'CREATE SCHEMA "tenant-a";'
    }

    void "H2 does not execute an injected schema payload"() {
        given:
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:schema_handler_injection;DB_CLOSE_DELAY=-1')

        when:
        handler.useSchema(connection, Dialect.H2, 'PUBLIC; CREATE TABLE PWNED(id int); --')

        then:
        thrown(DataAccessException)
        connection.createStatement().withCloseable { statement ->
            def result = statement.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'PWNED'")
            result.next()
            assert result.getInt(1) == 0
            true
        }

        cleanup:
        connection?.close()
    }

    void "H2 can use a schema requiring identifier quoting"() {
        given:
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:schema_handler_quoted;DB_CLOSE_DELAY=-1')

        when:
        handler.createSchema(connection, Dialect.H2, 'tenant-a')
        handler.useSchema(connection, Dialect.H2, 'tenant-a')
        connection.createStatement().withCloseable { statement ->
            statement.execute('CREATE TABLE marker(id int)')
        }

        then:
        connection.createStatement().withCloseable { statement ->
            def result = statement.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_SCHEMA) = 'TENANT-A' AND TABLE_NAME = 'MARKER'")
            result.next()
            assert result.getInt(1) == 1
            true
        }

        cleanup:
        connection?.close()
    }

    void "H2 does not execute an injected schema creation payload"() {
        given:
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:schema_handler_create_injection;DB_CLOSE_DELAY=-1')

        when:
        handler.createSchema(connection, Dialect.H2, 'PUBLIC; CREATE TABLE PWNED(id int); --')

        then:
        connection.createStatement().withCloseable { statement ->
            def result = statement.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'PWNED'")
            result.next()
            assert result.getInt(1) == 0
            true
        }

        cleanup:
        connection?.close()
    }

    void "reads the schema setting with the query of each JDBC dialect"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        java.sql.ResultSet resultSet = Mock()
        connection.createStatement() >> statement

        when:
        String setting = handler.readSchemaSetting(connection, dialect)

        then:
        1 * statement.executeQuery(expectedSql) >> resultSet
        1 * resultSet.next() >> true
        1 * resultSet.getString(1) >> 'saved'
        setting == 'saved'

        where:
        dialect            | expectedSql
        Dialect.H2         | 'SELECT SCHEMA()'
        Dialect.POSTGRES   | "SELECT current_setting('search_path')"
        Dialect.MYSQL      | 'SELECT DATABASE()'
        Dialect.SQL_SERVER | 'SELECT DB_NAME()'
        Dialect.ORACLE     | "SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL"
    }

    void "reads no schema setting when the dialect has none"() {
        given:
        Connection connection = Mock()

        expect:
        handler.readSchemaSetting(connection, Dialect.ANSI) == null
    }

    void "a schema setting that is absent fails the read, so that the connection isn't switched"() {
        given: "for example no database selected on MySQL"
        Connection connection = Mock()
        Statement statement = Mock()
        java.sql.ResultSet resultSet = Mock()
        connection.createStatement() >> statement
        statement.executeQuery(_) >> resultSet
        resultSet.next() >> hasRow
        resultSet.getString(1) >> null

        when:
        handler.readSchemaSetting(connection, dialect)

        then:
        DataAccessException e = thrown()
        e.message.contains('no current schema or database to switch back to')

        where:
        dialect            | hasRow
        Dialect.MYSQL      | true
        Dialect.MYSQL      | false
        Dialect.H2         | true
        Dialect.POSTGRES   | true
        Dialect.SQL_SERVER | true
        Dialect.ORACLE     | true
    }

    void "an empty PostgreSQL search path is a schema setting"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        java.sql.ResultSet resultSet = Mock()
        connection.createStatement() >> statement
        statement.executeQuery(_) >> resultSet
        resultSet.next() >> true
        resultSet.getString(1) >> ''

        expect:
        handler.readSchemaSetting(connection, Dialect.POSTGRES) == ''
    }

    void "a failed read of the schema setting is a data access exception"() {
        given:
        Connection connection = Mock()
        connection.createStatement() >> { throw new java.sql.SQLException('closed') }

        when:
        handler.readSchemaSetting(connection, Dialect.H2)

        then:
        DataAccessException e = thrown()
        e.message.contains('Failed to read the schema setting')
    }

    void "restores the schema setting with the statement of each JDBC dialect"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        connection.createStatement() >> statement

        when:
        handler.restoreSchemaSetting(connection, dialect, setting)

        then:
        1 * statement.execute(expectedSql)

        where:
        dialect            | setting     | expectedSql
        Dialect.H2         | 'Tenant"A'  | 'SET SCHEMA "Tenant""A"'
        Dialect.MYSQL      | 'tenant`a'  | 'USE `tenant``a`'
        Dialect.SQL_SERVER | 'tenant]a'  | 'USE [tenant]]a]'
        Dialect.ORACLE     | 'Tenant'    | 'ALTER SESSION SET CURRENT_SCHEMA="Tenant"'
        Dialect.ANSI       | 'tenant_1'  | 'SET SCHEMA tenant_1;'
    }

    void "restores the whole PostgreSQL search path as a bound value"() {
        given:
        Connection connection = Mock()
        java.sql.PreparedStatement statement = Mock()

        when:
        handler.restoreSchemaSetting(connection, Dialect.POSTGRES, '"$user", public')

        then:
        1 * connection.prepareStatement("SELECT set_config('search_path', ?, false)") >> statement
        1 * statement.setString(1, '"$user", public')
        1 * statement.execute()
        1 * statement.close()
    }

    void "a failed or invalid restore of the schema setting is a data access exception"() {
        given:
        Connection connection = Mock()
        Statement statement = Mock()
        connection.createStatement() >> statement
        statement.execute(_) >> { throw new java.sql.SQLException('closed') }

        when:
        handler.restoreSchemaSetting(connection, Dialect.H2, 'tenant')

        then:
        DataAccessException failed = thrown()
        failed.message.contains('Failed to restore the schema setting')

        when:
        handler.restoreSchemaSetting(connection, Dialect.H2, '')

        then:
        DataAccessException invalid = thrown()
        invalid.message.contains('Invalid schema name')
    }

    void "a handler that doesn't read the schema setting restores it with useSchema"() {
        given:
        List<String> used = []
        JdbcSchemaHandler custom = new JdbcSchemaHandler() {
            @Override
            void createSchema(Connection connection, Dialect dialect, String name) {
            }

            @Override
            void useSchema(Connection connection, Dialect dialect, String name) {
                used << name
            }
        }

        expect:
        custom.readSchemaSetting(Mock(Connection), Dialect.H2) == null

        when:
        custom.restoreSchemaSetting(Mock(Connection), Dialect.H2, 'tenant')

        then:
        used == ['tenant']
    }
}
