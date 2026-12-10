package io.micronaut.data.r2dbc.mysql

import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.AbstractSchemaSettingSpec
import io.micronaut.data.r2dbc.operations.R2dbcSchemaHandler
import io.micronaut.data.runtime.config.SchemaGenerate
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactoryOptions
import reactor.core.publisher.Mono

class MySqlSchemaSettingSpec extends AbstractSchemaSettingSpec implements MySqlTestPropertyProvider {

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
            String url = context.getRequiredProperty("r2dbc.datasources.default.url", String).replaceFirst('^(r2dbc:[^/]+//[^/]+)/[^?]*', '$1')
            def options = ConnectionFactoryOptions.parse(url).mutate()
                    .option(ConnectionFactoryOptions.USER, context.getRequiredProperty("r2dbc.datasources.default.username", String))
                    .option(ConnectionFactoryOptions.PASSWORD, context.getRequiredProperty("r2dbc.datasources.default.password", String))
                    .build()
            def schemaHandler = context.getBean(R2dbcSchemaHandler)

        when:
            Mono.usingWhen(Mono.from(ConnectionFactories.get(options).create()),
                    (Connection connection) -> Mono.from(schemaHandler.readSchemaSetting(connection, Dialect.MYSQL)),
                    (Connection connection) -> connection.close()).block()

        then: "the read fails, so that the connection isn't switched to the schema of a tenant"
            DataAccessException e = thrown()
            e.message.contains("no current schema or database to switch back to")
    }
}
