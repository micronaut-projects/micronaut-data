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
package io.micronaut.data.jdbc.schemavalidation.postgres.sequences

import io.micronaut.context.ApplicationContext
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.jdbc.postgres.PostgresTestPropertyProvider
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.runtime.config.SchemaGenerate
import spock.lang.Specification

import javax.sql.DataSource

/**
 * The sequences are created and validated as the inserts resolve them in {@code nextval('...')}.
 */
class PostgresSequenceReferenceValidationSpec extends Specification implements PostgresTestPropertyProvider {

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.NONE
    }

    @Override
    List<String> packages() {
        return [getClass().package.name]
    }

    void 'the default sequence of a quoted table name that is not a valid identifier is created, validated and used'() {
        given:
        def context = ApplicationContext.run(properties)
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        dropObjects(dataSource)
        execute(dataSource, 'CREATE SCHEMA shared')

        when:"The schema is created and validated"
        ApplicationContext.run(properties + ['datasources.default.schema-generate': 'CREATE']).close()
        def validateContext = ApplicationContext.run(properties + ['datasources.default.schema-generate': 'VALIDATE'])

        then:
        noExceptionThrown()

        when:"The entities are inserted with the sequences"
        def orderItem = validateContext.getBean(OrderItemRepository).save(new OrderItem(name: 'first'))
        def sharedItem = validateContext.getBean(SharedSequenceItemRepository).save(new SharedSequenceItem(name: 'first'))

        then:"The sequence \"order-items_seq\" and the sequence of the schema shared were used"
        orderItem.id == 1L
        sharedItem.id == 1L
        query(dataSource, 'SELECT last_value FROM "order-items_seq"') == 1L
        query(dataSource, 'SELECT last_value FROM shared.item_seq') == 1L

        cleanup:
        validateContext?.close()
        dropObjects(dataSource)
        context?.close()
    }

    void 'a sequence referenced in another schema than the one of the table is validated in that schema'() {
        given:"The table in the default schema and its sequence in the schema shared"
        def context = ApplicationContext.run(properties)
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def validateProperties = properties + ['datasources.default.schema-generate': 'VALIDATE']
        dropObjects(dataSource)
        execute(dataSource, 'CREATE SCHEMA shared')
        execute(dataSource, 'CREATE TABLE shared_sequence_item (id BIGINT NOT NULL PRIMARY KEY, name VARCHAR(255) NOT NULL)')
        execute(dataSource, 'CREATE SEQUENCE shared.item_seq')
        execute(dataSource, 'CREATE TABLE "order-items" (id BIGINT NOT NULL PRIMARY KEY, name VARCHAR(255) NOT NULL)')
        execute(dataSource, 'CREATE SEQUENCE "order-items_seq"')

        when:
        ApplicationContext.run(validateProperties).close()

        then:
        noExceptionThrown()

        when:"The sequences only exist under other names: in the default schema, and with another case"
        execute(dataSource, 'DROP SEQUENCE shared.item_seq')
        execute(dataSource, 'CREATE SEQUENCE item_seq')
        execute(dataSource, 'DROP SEQUENCE "order-items_seq"')
        execute(dataSource, 'CREATE SEQUENCE "order-items_SEQ"')
        ApplicationContext.run(validateProperties).close()

        then:
        def e = thrown(Exception)
        def message = rootMessage(e)
        message.startsWith('Schema validation failed with 2 errors')
        message.contains('Expected sequence [shared.item_seq] for column [id] in table [shared_sequence_item] not found')
        message.contains('Expected sequence [order-items_seq] for column [id] in table [order-items] not found')

        cleanup:
        dropObjects(dataSource)
        context?.close()
    }

    private static void dropObjects(DataSource dataSource) {
        execute(dataSource, 'DROP TABLE IF EXISTS shared_sequence_item')
        execute(dataSource, 'DROP TABLE IF EXISTS "order-items"')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS item_seq')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS "order-items_seq"')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS "order-items_SEQ"')
        execute(dataSource, 'DROP SCHEMA IF EXISTS shared CASCADE')
    }

    private static void execute(DataSource dataSource, String sql) {
        dataSource.connection.withCloseable { connection ->
            connection.prepareStatement(sql).withCloseable { it.executeUpdate() }
        }
    }

    private static Long query(DataSource dataSource, String sql) {
        dataSource.connection.withCloseable { connection ->
            connection.prepareStatement(sql).withCloseable { statement ->
                statement.executeQuery().withCloseable { resultSet ->
                    resultSet.next() ? resultSet.getLong(1) : null
                }
            }
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e
        while (current.cause != null) {
            current = current.cause
        }
        return current.message
    }
}

@MappedEntity(value = "order-items", escape = true)
class OrderItem {
    @Id
    @GeneratedValue(GeneratedValue.Type.SEQUENCE)
    Long id
    String name
}

@MappedEntity("shared_sequence_item")
class SharedSequenceItem {
    @Id
    @GeneratedValue(value = GeneratedValue.Type.SEQUENCE, ref = "shared.item_seq")
    Long id
    String name
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface OrderItemRepository extends CrudRepository<OrderItem, Long> {
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface SharedSequenceItemRepository extends CrudRepository<SharedSequenceItem, Long> {
}
