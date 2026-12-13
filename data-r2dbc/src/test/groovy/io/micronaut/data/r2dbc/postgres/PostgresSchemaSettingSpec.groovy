package io.micronaut.data.r2dbc.postgres

import io.micronaut.data.r2dbc.AbstractSchemaSettingSpec
import io.micronaut.data.r2dbc.config.DataR2dbcConfiguration
import io.micronaut.data.r2dbc.operations.R2dbcSchemaHandler
import io.micronaut.data.runtime.config.SchemaGenerate
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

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
            def schemaHandler = context.getBean(R2dbcSchemaHandler)
            def dialect = context.getBean(DataR2dbcConfiguration).dialect

        when:
            List<String> settings = Mono.usingWhen(Mono.from(context.getBean(ConnectionFactory).create()), (Connection connection) -> {
                Mono<String> read = Mono.defer(() -> Mono.from(schemaHandler.readSchemaSetting(connection, dialect)))
                Mono<Void> emptySearchPath = Flux.from(connection.createStatement("SET search_path TO ''").execute()).flatMap(result -> result.getRowsUpdated()).then()
                return read.flatMap(original -> emptySearchPath.then(read)
                        .flatMap(before -> Mono.from(schemaHandler.useSchema(connection, dialect, otherSchema()))
                                .then(Mono.defer(() -> Mono.from(schemaHandler.restoreSchemaSetting(connection, dialect, before))))
                                .then(read)
                                .map(after -> [before, after]))
                        .flatMap(settings -> Mono.from(schemaHandler.restoreSchemaSetting(connection, dialect, original)).thenReturn(settings)))
            }, (Connection connection) -> connection.close()).block()

        then:
            settings[0] != null
            settings[1] == settings[0]
    }
}
