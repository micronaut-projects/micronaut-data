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
package io.micronaut.data.jdbc.config

import io.micronaut.context.ApplicationContext
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationResult
import io.micronaut.data.model.query.builder.sql.validation.SqlTableMappingValidator
import io.micronaut.data.model.schema.sql.SqlIndexMapping
import io.micronaut.data.model.schema.sql.SqlTableMapping
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata
import spock.lang.Specification

import javax.sql.DataSource

/**
 * A PostgreSQL unique index with an expression key is not unique on its plain columns.
 */
class PostgresExpressionIndexMetadataSpec extends Specification {

    void 'a unique index on (tenant_id, lower(email)) does not make tenant_id unique when read #how'() {
        given:
        def context = ApplicationContext.run([
                'datasources.default.dialect'        : 'POSTGRES',
                'datasources.default.db-type'        : 'postgresql',
                'datasources.default.schema-generate': 'NONE',
                'datasources.default.packages'       : 'io.micronaut.data.jdbc.config.none'
        ])
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.POSTGRES }
        def connection = dataSource.getConnection()
        execute(connection, 'DROP TABLE IF EXISTS expr_item')
        execute(connection, 'CREATE TABLE expr_item (id INT NOT NULL PRIMARY KEY, tenant_id INT NOT NULL, email VARCHAR(255) NOT NULL)')
        execute(connection, 'CREATE UNIQUE INDEX uk_expr_item_tenant_email ON expr_item (tenant_id, lower(email))')
        def mapping = new SqlTableMapping(null, 'expr_item', false, SqlTableMapping.TableType.MAIN, [], [], [], [], [],
                [new SqlIndexMapping('uk_expr_item_tenant', true, ['tenant_id'] as String[])], null)
        def reader = withQueries
                ? new JdbcSchemaMetadataReader(connection, Dialect.POSTGRES, JdbcSchemaMetadataReader.MetadataQueries.of(validator))
                : new JdbcSchemaMetadataReader(connection, Dialect.POSTGRES)

        when:
        def table = readTable(reader)
        def result = new SchemaValidationResult()
        validator.validateUniqueConstraints(mapping, table, result)

        then:"The index is read, it is not unique on tenant_id alone"
        table.indexes.any { it.name() == 'uk_expr_item_tenant_email' && it.unique() }
        result.warnings == ['Unique constraint [uk_expr_item_tenant] on columns [tenant_id] not found in table [expr_item]']

        and:"The schema query reports the expression key without a column name"
        !withQueries || table.indexes.find { it.name() == 'uk_expr_item_tenant_email' }.with { it.expressions() && it.columns() == ['tenant_id'] }

        when:"A unique index on tenant_id alone exists"
        execute(connection, 'CREATE UNIQUE INDEX uk_expr_item_tenant ON expr_item (tenant_id)')
        table = readTable(reader)
        result = new SchemaValidationResult()
        validator.validateUniqueConstraints(mapping, table, result)

        then:
        result.warnings.isEmpty()

        cleanup:
        if (connection != null) {
            execute(connection, 'DROP TABLE IF EXISTS expr_item')
            connection.close()
        }
        context?.close()

        where:
        withQueries << [true, false]
        how = withQueries ? 'with the schema query' : 'per table'
    }

    void 'an invalid unique index left by a failed concurrent build does not make its columns unique'() {
        given:
        def context = ApplicationContext.run([
                'datasources.default.dialect'        : 'POSTGRES',
                'datasources.default.db-type'        : 'postgresql',
                'datasources.default.schema-generate': 'NONE',
                'datasources.default.packages'       : 'io.micronaut.data.jdbc.config.none'
        ])
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.POSTGRES }
        def connection = dataSource.getConnection()
        connection.autoCommit = true
        execute(connection, 'DROP TABLE IF EXISTS expr_item')
        execute(connection, 'CREATE TABLE expr_item (id INT NOT NULL PRIMARY KEY, tenant_id INT NOT NULL, email VARCHAR(255) NOT NULL)')
        execute(connection, "INSERT INTO expr_item VALUES (1, 1, 'a'), (2, 1, 'b')")
        def mapping = new SqlTableMapping(null, 'expr_item', false, SqlTableMapping.TableType.MAIN, [], [], [], [], [],
                [new SqlIndexMapping('uk_expr_item_tenant', true, ['tenant_id'] as String[])], null)
        def reader = new JdbcSchemaMetadataReader(connection, Dialect.POSTGRES, JdbcSchemaMetadataReader.MetadataQueries.of(validator))

        when:"The concurrent build of the unique index fails on the duplicate tenant_id, leaving an invalid index"
        try {
            execute(connection, 'CREATE UNIQUE INDEX CONCURRENTLY uk_expr_item_tenant ON expr_item (tenant_id)')
        } catch (java.sql.SQLException ignored) {
            // duplicate key, the index is left invalid
        }
        def invalidIndexes = queryLong(connection, "SELECT count(*) FROM pg_catalog.pg_index i JOIN pg_catalog.pg_class c ON c.oid = i.indexrelid WHERE c.relname = 'uk_expr_item_tenant' AND NOT i.indisvalid")
        def table = readTable(reader)
        def result = new SchemaValidationResult()
        validator.validateUniqueConstraints(mapping, table, result)

        then:"The invalid index is not read, the unique constraint is reported missing"
        invalidIndexes == 1L
        !table.indexes.any { it.name() == 'uk_expr_item_tenant' }
        result.warnings == ['Unique constraint [uk_expr_item_tenant] on columns [tenant_id] not found in table [expr_item]']

        cleanup:
        if (connection != null) {
            execute(connection, 'DROP TABLE IF EXISTS expr_item')
            connection.close()
        }
        context?.close()
    }

    private static Long queryLong(java.sql.Connection connection, String sql) {
        try (def statement = connection.createStatement()) {
            def resultSet = statement.executeQuery(sql)
            return resultSet.next() ? resultSet.getLong(1) : null
        }
    }

    private static SqlTableMetadata readTable(JdbcSchemaMetadataReader reader) {
        def key = reader.identifierMatcher().mappedTableKey('expr_item', false)
        return reader.readTables(null, [key] as Set, true).tables()[key]
    }

    private static void execute(java.sql.Connection connection, String sql) {
        try (def statement = connection.createStatement()) {
            statement.execute(sql)
        }
    }
}
