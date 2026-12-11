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
 * The sequences of names with property placeholders are quoted and qualified on the declared names, the same way
 * by the schema creation, the inserts and the schema validation.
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

    Map<String, String> placeholderProperties() {
        // The table name is mixed case, the property key of the sequence ref has a dot
        return ['pg-sequence.table': 'Orders', 'id.sequence': 'item_seq']
    }

    void 'sequences named with property placeholders are created, validated and used'() {
        given:
        def context = ApplicationContext.run(properties + placeholderProperties())
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        dropObjects(dataSource)
        execute(dataSource, 'CREATE SCHEMA app')

        expect:"The connection default schema is not the schema app of the table"
        queryString(dataSource, 'SELECT current_schema()') != 'app'

        when:"The schema is created and validated"
        ApplicationContext.run(properties + placeholderProperties() + ['datasources.default.schema-generate': 'CREATE']).close()
        def validateContext = ApplicationContext.run(properties + placeholderProperties() + ['datasources.default.schema-generate': 'VALIDATE'])

        then:
        noExceptionThrown()

        when:"The entities are inserted with the sequences"
        def order = validateContext.getBean(PlaceholderOrderRepository).save(new PlaceholderOrder(name: 'first'))
        def item = validateContext.getBean(PlaceholderRefItemRepository).save(new PlaceholderRefItem(name: 'first'))

        then:"The quoted sequence \"Orders_seq\" and the sequence item_seq of the schema app of the table were used"
        order.id == 1L
        item.id == 1L
        query(dataSource, 'SELECT last_value FROM "Orders_seq"') == 1L
        query(dataSource, 'SELECT last_value FROM app.item_seq') == 1L
        query(dataSource, "SELECT count(*) FROM pg_catalog.pg_class WHERE relname IN ('orders_seq', 'item_seq') AND relnamespace = 'public'::regnamespace") == 0L

        when:"The sequences only exist with the folded name and in the connection default schema"
        validateContext.close()
        execute(dataSource, 'DROP SEQUENCE "Orders_seq"')
        execute(dataSource, 'CREATE SEQUENCE orders_seq')
        execute(dataSource, 'DROP SEQUENCE app.item_seq')
        execute(dataSource, 'CREATE SEQUENCE public.item_seq')
        ApplicationContext.run(properties + placeholderProperties() + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        def e = thrown(Exception)
        def message = rootMessage(e)
        message.startsWith('Schema validation failed with 2 errors')
        message.contains('Expected sequence [Orders_seq] for column [id] in table [Orders] not found')
        message.contains('Expected sequence [item_seq] for column [id] in table [placeholder_ref_item] not found')

        cleanup:
        validateContext?.close()
        dropObjects(dataSource)
        context?.close()
    }

    private static void dropObjects(DataSource dataSource) {
        execute(dataSource, 'DROP TABLE IF EXISTS "Orders"')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS "Orders_seq"')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS orders_seq')
        execute(dataSource, 'DROP SEQUENCE IF EXISTS public.item_seq')
        execute(dataSource, 'DROP SCHEMA IF EXISTS app CASCADE')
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
