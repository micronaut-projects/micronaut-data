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
package io.micronaut.data.jdbc.schemavalidation.postgres.sequenceplaceholders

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
 * The sequences of names with property placeholders are quoted and qualified on the resolved names, the same way
 * by the schema creation, the inserts and the schema validation, like the names without placeholders.
 */
class PostgresSequencePlaceholderValidationSpec extends Specification implements PostgresTestPropertyProvider {

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.NONE
    }

    @Override
    List<String> packages() {
        return [getClass().package.name]
    }

    void 'sequences named with property placeholders are created, validated and used with id.sequence #sequenceRef'() {
        given:"The table name is mixed case, the property key of the sequence ref has a dot"
        def placeholderProperties = ['pg-sequence.table': 'Orders', 'id.sequence': sequenceRef]
        def context = ApplicationContext.run(properties + placeholderProperties)
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        dropObjects(dataSource)
        execute(dataSource, 'CREATE SCHEMA app')
        execute(dataSource, 'CREATE SCHEMA shared')

        expect:"The connection default schema is not the schema app of the table"
        queryString(dataSource, 'SELECT current_schema()') != 'app'

        when:"The schema is created and validated"
        ApplicationContext.run(properties + placeholderProperties + ['datasources.default.schema-generate': 'CREATE']).close()
        def validateContext = ApplicationContext.run(properties + placeholderProperties + ['datasources.default.schema-generate': 'VALIDATE'])

        then:
        noExceptionThrown()

        when:"The entities are inserted with the sequences"
        def order = validateContext.getBean(PlaceholderOrderRepository).save(new PlaceholderOrder(name: 'first'))
        def item = validateContext.getBean(PlaceholderRefItemRepository).save(new PlaceholderRefItem(name: 'first'))

        then:"The sequence Orders_seq, folded like the literal name, and the sequence of the resolved ref were used"
        order.id == 1L
        item.id == 1L
        query(dataSource, 'SELECT last_value FROM orders_seq') == 1L
        query(dataSource, "SELECT last_value FROM ${usedSequence}") == 1L
        query(dataSource, "SELECT count(*) FROM pg_catalog.pg_class WHERE relname = 'Orders_seq' OR (relname = 'item_seq' AND relnamespace = 'public'::regnamespace)") == 0L

        when:"The sequences only exist quoted and in another schema"
        validateContext.close()
        execute(dataSource, 'DROP SEQUENCE orders_seq')
        execute(dataSource, 'CREATE SEQUENCE "Orders_seq"')
        execute(dataSource, "DROP SEQUENCE ${usedSequence}")
        execute(dataSource, "CREATE SEQUENCE ${otherSequence}")
        ApplicationContext.run(properties + placeholderProperties + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        def e = thrown(Exception)
        def message = rootMessage(e)
        message.startsWith('Schema validation failed with 2 errors')
        message.contains('Expected sequence [Orders_seq] for column [id] in table [Orders] not found')
        message.contains("Expected sequence [${sequenceRef}] for column [id] in table [placeholder_ref_item] not found")

        cleanup:
        validateContext?.close()
        dropObjects(dataSource)
        context?.close()

        where:
        sequenceRef       || usedSequence      | otherSequence
        'item_seq'        || 'app.item_seq'    | 'public.item_seq'
        'shared.item_seq' || 'shared.item_seq' | 'app.item_seq'
    }

    private static void dropObjects(DataSource dataSource) {
        execute(dataSource, 'DROP TABLE IF EXISTS "Orders"')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS "Orders_seq"')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS orders_seq')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS public.item_seq')
        execute(dataSource, 'DROP SCHEMA IF EXISTS app CASCADE')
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

    private static String queryString(DataSource dataSource, String sql) {
        dataSource.connection.withCloseable { connection ->
            connection.prepareStatement(sql).withCloseable { statement ->
                statement.executeQuery().withCloseable { resultSet ->
                    resultSet.next() ? resultSet.getString(1) : null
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

@MappedEntity('${pg-sequence.table}')
class PlaceholderOrder {
    @Id
    @GeneratedValue(GeneratedValue.Type.SEQUENCE)
    Long id
    String name
}

@MappedEntity(value = "placeholder_ref_item", schema = "app")
class PlaceholderRefItem {
    @Id
    @GeneratedValue(value = GeneratedValue.Type.SEQUENCE, ref = '${id.sequence}')
    Long id
    String name
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PlaceholderOrderRepository extends CrudRepository<PlaceholderOrder, Long> {
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PlaceholderRefItemRepository extends CrudRepository<PlaceholderRefItem, Long> {
}
