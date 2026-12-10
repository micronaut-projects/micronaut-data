package io.micronaut.data.jdbc.mysql

import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.jdbc.AbstractSchemaSettingSpec
import io.micronaut.data.jdbc.operations.JdbcSchemaHandler
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.runtime.config.SchemaGenerate

import java.sql.Connection
import java.sql.DriverManager

class MySqlSchemaSettingSpec extends AbstractSchemaSettingSpec implements MySQLTestPropertyProvider {

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.NONE
    }

    @Override
    String otherSchema() {
        return "information_schema"
    }

    void "a connection without a database has no schema setting to switch back to"() {
        given: "a connection to the server without a database: there is no statement that switches it back to no database"
            String url = context.getRequiredProperty("datasources.default.url", String).replaceFirst('^(jdbc:mysql://[^/]+)/[^?]*', '$1/')
            Connection connection = DriverManager.getConnection(url,
                    context.getRequiredProperty("datasources.default.username", String),
                    context.getRequiredProperty("datasources.default.password", String))
            def schemaHandler = context.getBean(JdbcSchemaHandler)

        when:
            schemaHandler.readSchemaSetting(connection, Dialect.MYSQL)

        then: "the read fails, so that the connection isn't switched to the schema of a tenant"
            DataAccessException e = thrown()
            e.message.contains("no current schema or database to switch back to")

        cleanup:
            connection?.close()
    }
}
