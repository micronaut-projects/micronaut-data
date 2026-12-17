package io.micronaut.data.jdbc.postgres

import io.micronaut.data.jdbc.AbstractSchemaSettingSpec
import io.micronaut.data.jdbc.config.DataJdbcConfiguration
import io.micronaut.data.jdbc.operations.JdbcSchemaHandler
import io.micronaut.data.jdbc.runtime.JdbcOperations
import io.micronaut.data.runtime.config.SchemaGenerate

class PostgresSchemaSettingSpec extends AbstractSchemaSettingSpec implements PostgresTestPropertyProvider {

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.NONE
    }

    @Override
    String otherSchema() {
        return "information_schema"
    }

    void "an empty search path is a schema setting that is restored"() {
        given:
            def schemaHandler = context.getBean(JdbcSchemaHandler)
            def dialect = context.getBean(DataJdbcConfiguration).dialect

        when:
            def settings = context.getBean(JdbcOperations).execute { connection ->
                String original = schemaHandler.readSchemaSetting(connection, dialect)
                connection.createStatement().withCloseable { it.execute("SET search_path TO ''") }
                String before = schemaHandler.readSchemaSetting(connection, dialect)
                schemaHandler.useSchema(connection, dialect, otherSchema())
                schemaHandler.restoreSchemaSetting(connection, dialect, before)
                String after = schemaHandler.readSchemaSetting(connection, dialect)
                schemaHandler.restoreSchemaSetting(connection, dialect, original)
                [before, after]
            }

        then:
            settings[0] != null
            settings[1] == settings[0]
    }
}
