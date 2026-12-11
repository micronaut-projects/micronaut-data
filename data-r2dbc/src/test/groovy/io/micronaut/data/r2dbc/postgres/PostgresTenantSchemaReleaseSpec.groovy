/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.r2dbc.postgres

import io.micronaut.context.ApplicationContext
import io.micronaut.data.r2dbc.h2.tenantschema.TestTenantResolver
import io.micronaut.data.r2dbc.operations.R2dbcOperations
import io.micronaut.data.runtime.config.SchemaGenerate
import io.r2dbc.spi.Connection
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * A connection of the R2DBC operations is switched back to its schema when it is released, after the transaction that
 * the work left open on it ended, so that the end of the transaction doesn't undo the switch back. The pool has a
 * single connection, so every call reuses the physical connection of the previous one.
 */
class PostgresTenantSchemaReleaseSpec extends Specification implements PostgresTestPropertyProvider {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(properties + [
            'tenant-schema-spec'                         : true,
            'r2dbc.datasources.default.options.maxSize'  : '1',
            'micronaut.data.multi-tenancy.mode'          : 'SCHEMA'
    ])

    @Shared
    R2dbcOperations operations = context.getBean(R2dbcOperations)

    @Shared
    TestTenantResolver tenantResolver = context.getBean(TestTenantResolver)

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.NONE
    }

    @Override
    boolean usePool() {
        return true
    }

    void cleanup() {
        tenantResolver.tenant = null
    }

    void "a connection released with a transaction open is switched back to its schema"() {
        given:
            String original = searchPath()

        when: "the work of a tenant leaves a transaction open"
            tenantResolver.tenant = "information_schema"
            String inScope = Flux.from(operations.withConnection { Connection connection ->
                Mono.from(connection.beginTransaction()).thenMany(read(connection))
            }).blockLast()
            tenantResolver.tenant = null

        then: "the transaction is rolled back before the connection is switched back"
            inScope == "information_schema"
            searchPath() == original
    }

    void "a connection released with a failed transaction is switched back to its schema"() {
        given:
            String original = searchPath()

        when: "the work of a tenant leaves a failed transaction"
            tenantResolver.tenant = "information_schema"
            String inScope = Flux.from(operations.withConnection { Connection connection ->
                Mono.from(connection.beginTransaction())
                        .thenMany(read(connection))
                        .collectList()
                        .flatMap(values -> Flux.from(connection.createStatement("SELECT 1 / 0").execute())
                                .flatMap(result -> result.getRowsUpdated())
                                .then()
                                .onErrorResume(e -> Mono.empty())
                                .thenReturn(values.first()))
            }).blockLast()
            tenantResolver.tenant = null

        then:
            inScope == "information_schema"
            searchPath() == original
    }

    private String searchPath() {
        return Flux.from(operations.withConnection { Connection connection -> read(connection) }).blockLast()
    }

    private static Flux<String> read(Connection connection) {
        return Flux.from(connection.createStatement("SELECT current_setting('search_path')").execute())
                .flatMap(result -> result.map((row, metadata) -> row.get(0, String)))
    }
}
