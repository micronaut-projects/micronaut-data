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
package io.micronaut.data.r2dbc.postgres.sequenceplaceholder

import io.micronaut.context.ApplicationContext
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import io.micronaut.data.r2dbc.postgres.PostgresTestPropertyProvider
import io.micronaut.data.repository.reactive.ReactorCrudRepository
import io.micronaut.data.runtime.config.SchemaGenerate
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification
import spock.lang.Unroll

/**
 * The R2DBC schema generation resolves the property placeholders of the generated statements, like the sequence
 * references of names with placeholders, both with the batch and with the single statements.
 */
class PostgresR2dbcSequencePlaceholderSpec extends Specification implements PostgresTestPropertyProvider {

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.NONE
    }

    @Override
    List<String> packages() {
        return [getClass().package.name]
    }

    @Unroll
    void 'the sequences of names with placeholders are created and used with batch generation #batch and id.sequence #sequenceRef'() {
        given:"The schemas, created before the schema generation"
        def setupContext = ApplicationContext.run(properties)
        def connectionFactory = setupContext.getBean(ConnectionFactory)
        execute(connectionFactory, 'DROP SCHEMA IF EXISTS r2app CASCADE', 'DROP SCHEMA IF EXISTS r2shared CASCADE',
                'DROP TABLE IF EXISTS "R2Orders"', 'DROP SEQUENCE IF EXISTS r2orders_seq',
                'CREATE SCHEMA r2app', 'CREATE SCHEMA r2shared')

        when:"The schema is created with the placeholders of the table name and of the sequence ref"
        def context = ApplicationContext.run(properties + [
                'r2dbc.datasources.default.schema-generate': 'CREATE',
                'r2dbc.datasources.default.batch-generate' : batch,
                'r2-sequence.table'                         : 'R2Orders',
                'id.sequence'                               : sequenceRef
        ])
        def order = context.getBean(R2PlaceholderOrderRepository).save(new R2PlaceholderOrder(name: 'first')).block()
        def item = context.getBean(R2PlaceholderRefItemRepository).save(new R2PlaceholderRefItem(name: 'first')).block()

        then:"The inserts use the sequences the schema generation created"
        order.id == 1L
        item.id == 1L
        query(connectionFactory, 'SELECT last_value FROM r2orders_seq') == 1L
        query(connectionFactory, "SELECT last_value FROM ${usedSequence}") == 1L

        cleanup:
        context?.close()
        execute(connectionFactory, 'DROP SCHEMA IF EXISTS r2app CASCADE', 'DROP SCHEMA IF EXISTS r2shared CASCADE',
                'DROP TABLE IF EXISTS "R2Orders"', 'DROP SEQUENCE IF EXISTS r2orders_seq')
        setupContext?.close()

        where:
        batch | sequenceRef            || usedSequence
        true  | 'r2_item_seq'          || 'r2app.r2_item_seq'
        false | 'r2_item_seq'          || 'r2app.r2_item_seq'
        true  | 'r2shared.r2_item_seq' || 'r2shared.r2_item_seq'
        false | 'r2shared.r2_item_seq' || 'r2shared.r2_item_seq'
    }

    private static void execute(ConnectionFactory connectionFactory, String... statements) {
        Mono.usingWhen(Mono.from(connectionFactory.create()), { Connection connection ->
            Flux.fromArray(statements)
                    .concatMap { sql -> Flux.from(connection.createStatement(sql).execute()).flatMap { it.rowsUpdated } }
                    .then()
        }, { Connection connection -> connection.close() }).block()
    }

    private static Long query(ConnectionFactory connectionFactory, String sql) {
        Mono.usingWhen(Mono.from(connectionFactory.create()), { Connection connection ->
            Flux.from(connection.createStatement(sql).execute())
                    .flatMap { result -> result.map { row, metadata -> row.get(0, Long) } }
                    .next()
        }, { Connection connection -> connection.close() }).block()
    }
}

@MappedEntity('${r2-sequence.table}')
class R2PlaceholderOrder {
    @Id
    @GeneratedValue(GeneratedValue.Type.SEQUENCE)
    Long id
    String name
}

@MappedEntity(value = "r2_placeholder_ref_item", schema = "r2app")
class R2PlaceholderRefItem {
    @Id
    @GeneratedValue(value = GeneratedValue.Type.SEQUENCE, ref = '${id.sequence}')
    Long id
    String name
}

@R2dbcRepository(dialect = Dialect.POSTGRES)
interface R2PlaceholderOrderRepository extends ReactorCrudRepository<R2PlaceholderOrder, Long> {
}

@R2dbcRepository(dialect = Dialect.POSTGRES)
interface R2PlaceholderRefItemRepository extends ReactorCrudRepository<R2PlaceholderRefItem, Long> {
}
