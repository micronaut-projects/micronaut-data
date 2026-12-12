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
package io.micronaut.data.jdbc.schemavalidation.postgres.numericscale

import io.micronaut.context.ApplicationContext
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.MappedProperty
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.postgres.PostgresTestPropertyProvider
import io.micronaut.data.model.DataType
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationResult
import io.micronaut.data.model.query.builder.sql.validation.SqlTableMappingValidator
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.model.schema.sql.SqlColumnMapping
import io.micronaut.data.model.schema.sql.SqlDbType
import io.micronaut.data.model.schema.sql.SqlTableMapping
import io.micronaut.data.model.schema.sql.metadata.SqlColumnMetadata
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata
import io.micronaut.data.runtime.config.SchemaGenerate
import spock.lang.Specification

import javax.sql.DataSource

/**
 * The negative scale of a PostgreSQL numeric column, which pgJDBC reports encoded.
 */
class PostgresNumericScaleValidationSpec extends Specification implements PostgresTestPropertyProvider {

    @Override
    SchemaGenerate schemaGenerate() {
        return SchemaGenerate.CREATE_DROP
    }

    @Override
    List<String> packages() {
        return [getClass().package.name]
    }

    void 'a negative numeric scale reported by the driver is validated'() {
        given:"A NUMERIC(2, -3) column, created from the mapping"
        def context = ApplicationContext.run(properties)
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.POSTGRES }

        when:"The column metadata is read from the database"
        SqlColumnMetadata column = dataSource.connection.withCloseable { connection ->
            connection.metaData.getColumns(null, null, 'rounded_amount_item', 'amount').withCloseable { rs ->
                rs.next()
                new SqlColumnMetadata('amount', rs.getInt('DATA_TYPE'), rs.getString('TYPE_NAME'), rs.getInt('COLUMN_SIZE'),
                        rs.getInt('DECIMAL_DIGITS'), true)
            }
        }
        def metadata = new SqlTableMetadata(null, null, 'rounded_amount_item')
        metadata.addColumn(column)

        then:"pgJDBC reports the scale as an unsigned 11 bits field"
        column.columnSize() == 2
        column.decimalDigits() == 2045

        and:"The column matches the scale -3, not another one"
        validate(validator, metadata, 'NUMERIC(2, -3)').warnings.isEmpty()
        validate(validator, metadata, 'NUMERIC(2, -2)').warnings ==
                ['Column [amount] in table [rounded_amount_item] has precision and scale [2,-3] which is different from the mapped [2,-2]']

        when:"The created schema is validated"
        ApplicationContext.run(properties + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        noExceptionThrown()

        cleanup:
        context?.close()
    }

    private static SchemaValidationResult validate(SqlTableMappingValidator validator, SqlTableMetadata metadata, String definition) {
        def mapping = new SqlTableMapping(null, 'rounded_amount_item', false, SqlTableMapping.TableType.MAIN, [], [
                new SqlColumnMapping('amount', DataType.BIGDECIMAL, SqlDbType.NUMERIC, false, null, false, false,
                        io.micronaut.data.annotation.GeneratedValue.Type.AUTO, definition)
        ])
        def result = new SchemaValidationResult()
        validator.validateTable(mapping, metadata, SqlDialectOptions.defaults(Dialect.POSTGRES), result)
        return result
    }
}

@MappedEntity(value = "rounded_amount_item", escape = false)
class RoundedAmountItem {
    @Id
    @GeneratedValue
    Long id
    @MappedProperty(definition = "NUMERIC(2, -3)")
    BigDecimal amount
}
