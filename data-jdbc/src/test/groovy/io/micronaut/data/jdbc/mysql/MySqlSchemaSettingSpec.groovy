package io.micronaut.data.jdbc.mysql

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

        expect: "nothing is read, so the setting isn't restored, as before"
            schemaHandler.readSchemaSetting(connection, Dialect.MYSQL) == null

        cleanup:
            connection?.close()
    }
}
