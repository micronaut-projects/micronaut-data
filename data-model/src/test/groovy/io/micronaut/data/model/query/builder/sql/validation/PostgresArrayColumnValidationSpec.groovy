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
package io.micronaut.data.model.query.builder.sql.validation

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.model.DataType
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions
import io.micronaut.data.model.schema.sql.SqlColumnMapping
import io.micronaut.data.model.schema.sql.SqlDbType
import io.micronaut.data.model.schema.sql.SqlTableMapping
import io.micronaut.data.model.schema.sql.metadata.SqlColumnMetadata
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata
import spock.lang.Specification

import java.sql.Types

/**
 * A column declared as a PostgreSQL array must be an array column.
 */
class PostgresArrayColumnValidationSpec extends Specification {

    void 'a column defined as #definition stored in a #typeName column is #outcome'() {
        given:
        def mapping = new SqlTableMapping(null, 'array_item', false, SqlTableMapping.TableType.MAIN, [], [
                new SqlColumnMapping('numbers', DataType.INTEGER_ARRAY, SqlDbType.ARRAY, null, null, null, true, false,
                        GeneratedValue.Type.AUTO, definition, null)
        ])
        def metadata = new SqlTableMetadata(null, null, 'array_item')
        metadata.addColumn(new SqlColumnMetadata('numbers', type, typeName, 10, 0, false))
        def result = new SchemaValidationResult()

        when:
        new PostgresSqlTableMappingValidator().validateTable(mapping, metadata, SqlDialectOptions.defaults(Dialect.POSTGRES), result)

        then:
        result.errors.isEmpty()
        result.warnings == (valid ? [] : ["Column [numbers] in table [array_item] of type [${typeName}] is mapped to definition [${definition}] (custom column definitions are not verified strictly)".toString()])

        where:
        definition    | type          | typeName || valid
        'integer[]'   | Types.ARRAY   | '_int4'  || true
        'int4[][]'    | Types.ARRAY   | '_int4'  || true
        'integer[3]'  | Types.ARRAY   | '_int4'  || true
        'integer'     | Types.INTEGER | 'int4'   || true
        'integer[]'   | Types.INTEGER | 'int4'   || false
        'integer[]'   | Types.ARRAY   | '_text'  || false
        'integer'     | Types.ARRAY   | '_int4'  || false
        outcome = valid ? 'accepted' : 'reported'
    }

    void 'a column mapped to an array stored in a scalar column is an error'() {
        given:
        def mapping = new SqlTableMapping(null, 'array_item', false, SqlTableMapping.TableType.MAIN, [], [
                new SqlColumnMapping('numbers', DataType.INTEGER_ARRAY, SqlDbType.ARRAY)
        ])
        def metadata = new SqlTableMetadata(null, null, 'array_item')
        metadata.addColumn(new SqlColumnMetadata('numbers', Types.INTEGER, 'int4', 10, 0, false))
        def result = new SchemaValidationResult()

        when:
        new PostgresSqlTableMappingValidator().validateTable(mapping, metadata, SqlDialectOptions.defaults(Dialect.POSTGRES), result)

        then:
        result.errors == ['Column [numbers] in table [array_item] of type [int4] is mapped to [ARRAY]']
    }
}
