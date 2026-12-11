/*
 * Copyright 2017-2025 original authors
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
package io.micronaut.data.model.query.builder.sql.validation;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions;
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils;
import io.micronaut.data.model.schema.sql.SqlColumnMapping;
import io.micronaut.data.model.schema.sql.SqlDbType;
import io.micronaut.data.model.schema.sql.SqlSequenceMapping;
import io.micronaut.data.model.schema.sql.SqlTableMapping;
import io.micronaut.data.model.schema.sql.metadata.SqlColumnMetadata;
import jakarta.inject.Singleton;

/**
 * A validator for PostgreSQL table mappings, extending the {@link BaseSqlTableMappingValidator} to provide
 * PostgreSQL-specific validation logic for SQL table mappings against actual table metadata from the database.
 * <p>
 * This class is designed to be used with PostgreSQL databases and supports the {@link Dialect#POSTGRES} dialect.
 * JSON properties can be stored in both {@code jsonb} (the generated type) and {@code json} columns.
 *
 * @since 4.13.0
 */
@Internal
@Singleton
final class PostgresSqlTableMappingValidator extends BaseSqlTableMappingValidator {
    // The range of the numeric scale and of its 11 bits field in the type modifier
    private static final int MAX_NUMERIC_SCALE = 1000;
    private static final int NUMERIC_SCALE_FIELD_RANGE = 2048;

    @Override
    public Dialect getSupportedDialect() {
        return Dialect.POSTGRES;
    }

    @Override
    public String getSequenceNamesQuery() {
        return "SELECT sequence_name FROM information_schema.sequences WHERE sequence_schema = ?";
    }

    @Override
    public String getSequenceReferenceQuery() {
        // Resolved like nextval('reference') resolves it: a qualified reference in its schema, an unqualified one in the search path
        return "SELECT 1 FROM pg_catalog.pg_class WHERE oid = to_regclass(?) AND relkind = 'S'";
    }

    @Override
    public String getSequenceReference(SqlTableMapping tableMapping, SqlSequenceMapping sequence, Dialect dialect) {
        return SqlSchemaUtils.postgresSequenceReference(tableMapping.schema(), SqlSchemaUtils.sequenceName(tableMapping, sequence),
            tableMapping.escape());
    }

    @Override
    public String getColumnTypeDefinitionsQuery() {
        return """
            SELECT c.relname, a.attname, format_type(a.atttypid, a.atttypmod)
            FROM pg_catalog.pg_attribute a
            JOIN pg_catalog.pg_class c ON a.attrelid = c.oid
            JOIN pg_catalog.pg_namespace n ON c.relnamespace = n.oid
            JOIN pg_catalog.pg_type t ON a.atttypid = t.oid
            WHERE n.nspname = ? AND t.typname IN ('vector', 'halfvec', 'sparsevec') AND a.attnum > 0 AND NOT a.attisdropped""";
    }

    @Override
    public String getPrimaryKeysQuery() {
        // The catalog, the information schema only shows the constraints of the tables the user owns or can modify
        return """
            SELECT c.relname, a.attname, k.position
            FROM pg_catalog.pg_constraint con
            JOIN pg_catalog.pg_class c ON c.oid = con.conrelid
            JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
            CROSS JOIN LATERAL unnest(con.conkey) WITH ORDINALITY AS k(attnum, position)
            JOIN pg_catalog.pg_attribute a ON a.attrelid = con.conrelid AND a.attnum = k.attnum
            WHERE con.contype = 'p' AND n.nspname = ?""";
    }

    @Override
    public String getIndexesQuery() {
        // An expression has no attribute (attnum 0), its column name is null. The key columns are followed
        // by the INCLUDE columns, which are not the index key. A partial index (with a predicate) is not unique for all the rows.
        // An invalid index (a failed concurrent build) is not used
        return """
            SELECT ct.relname, ci.relname, CASE WHEN i.indisunique AND i.indpred IS NULL THEN 1 ELSE 0 END, a.attname, k.position
            FROM pg_catalog.pg_index i
            JOIN pg_catalog.pg_class ct ON ct.oid = i.indrelid
            JOIN pg_catalog.pg_class ci ON ci.oid = i.indexrelid
            JOIN pg_catalog.pg_namespace n ON n.oid = ct.relnamespace
            CROSS JOIN LATERAL unnest(i.indkey::int2[]) WITH ORDINALITY AS k(attnum, position)
            LEFT JOIN pg_catalog.pg_attribute a ON a.attrelid = ct.oid AND a.attnum = k.attnum AND k.attnum > 0
            WHERE n.nspname = ? AND i.indisvalid AND k.position <= i.indnkeyatts""";
    }

    /**
     * pgJDBC reports the scale of a numeric column as the scale field of the type modifier, 11 bits stored unsigned
     * ({@code (typmod - 4) & 0xFFFF}), so the negative scale of PostgreSQL 15, like -3 in {@code NUMERIC(2, -3)}, is
     * reported as 2045. The scale is between -1000 and 1000, a larger value is decoded as a negative scale.
     */
    @Override
    protected int numericScale(SqlColumnMetadata columnMetadata) {
        int scale = columnMetadata.decimalDigits();
        return scale > MAX_NUMERIC_SCALE ? scale - NUMERIC_SCALE_FIELD_RANGE : scale;
    }

    @Override
    protected boolean matchingDialectDefinedColumnType(String expectedType, SqlColumnMetadata columnMetadata, SqlDialectOptions dialectOptions) {
        return matchingArrayType(expectedType, columnMetadata);
    }

    /**
     * PostgreSQL reports an array column with the name of its array type, the element type name prefixed with an underscore
     * (like {@code _int4} for {@code integer[]}), whatever the number of dimensions.
     */
    private static boolean matchingArrayType(String expectedType, SqlColumnMetadata columnMetadata) {
        String typeName = columnMetadata.typeName();
        if (!expectedType.endsWith(ARRAY_DIMENSION) || typeName == null || !typeName.startsWith("_")) {
            return false;
        }
        String expectedElementType = expectedType.substring(0, expectedType.indexOf(ARRAY_DIMENSION));
        return expectedElementType.equals(normalizeTypeName(typeName.substring(1)));
    }

    @Override
    protected boolean matchingDialectColumnType(SqlColumnMapping columnMapping, SqlColumnMetadata columnMetadata) {
        if (columnMapping.getDbType() == SqlDbType.JSON || columnMapping.getDbType() == SqlDbType.JSON_OBJECT) {
            return "json".equalsIgnoreCase(columnMetadata.typeName()) || "jsonb".equalsIgnoreCase(columnMetadata.typeName());
        }
        return false;
    }
}
