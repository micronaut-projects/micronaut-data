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
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions;
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils;
import io.micronaut.data.model.schema.sql.SqlIndexMapping;
import io.micronaut.data.model.schema.sql.SqlSequenceMapping;
import io.micronaut.data.model.schema.sql.SqlTableMapping;
import io.micronaut.data.model.schema.sql.metadata.SqlIdentifierMatcher;
import io.micronaut.data.model.schema.sql.metadata.SqlIndexMetadata;
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Validates SQL table mappings against the actual table metadata from the database.
 * <p>
 * Implementations of this interface are responsible for checking that the table and column definitions
 * extracted from a {@link PersistentEntity} match the corresponding metadata from the database.
 * <p>
 * This interface is intended for internal use within the Micronaut Data framework.
 *
 * @since 4.13.0
 * @author radovanradic
 */
@Internal
public interface SqlTableMappingValidator {

    /**
     * Validates a table definition based on {@link PersistentEntity} mapping against its actual corresponding metadata from the database.
     *
     * @param tableMapping    The SQL table mapping from {@link PersistentEntity} to validate
     * @param tableMetadata   The SQL table metadata from the database to compare against
     * @throws SchemaValidationException When expected column not found or is not matching expected type
     */
    default void validateTable(SqlTableMapping tableMapping, SqlTableMetadata tableMetadata) {
        validateTable(tableMapping, tableMetadata, SqlDialectOptions.defaults(getSupportedDialect()));
    }

    /**
     * Validates a table definition based on {@link PersistentEntity} mapping against its actual corresponding metadata from the database.
     *
     * @param tableMapping    The SQL table mapping from {@link PersistentEntity} to validate
     * @param tableMetadata   The SQL table metadata from the database to compare against
     * @param dialectOptions  The dialect options
     * @throws SchemaValidationException When expected column not found or is not matching expected type
     */
    void validateTable(SqlTableMapping tableMapping, SqlTableMetadata tableMetadata, SqlDialectOptions dialectOptions);

    /**
     * Validates a table definition based on {@link PersistentEntity} mapping against its actual corresponding metadata from the database,
     * collecting all errors and warnings into the given result instead of failing on the first one.
     * <p>
     * The default implementation delegates to {@link #validateTable(SqlTableMapping, SqlTableMetadata, SqlDialectOptions)}
     * and collects the thrown {@link SchemaValidationException} as an error, so that implementations of the previous
     * contract keep working.
     *
     * @param tableMapping    The SQL table mapping from {@link PersistentEntity} to validate
     * @param tableMetadata   The SQL table metadata from the database to compare against
     * @param dialectOptions  The dialect options
     * @param result          The validation result collecting the problems found
     * @since 5.3.0
     */
    default void validateTable(SqlTableMapping tableMapping, SqlTableMetadata tableMetadata, SqlDialectOptions dialectOptions, SchemaValidationResult result) {
        try {
            validateTable(tableMapping, tableMetadata, dialectOptions);
        } catch (SchemaValidationException e) {
            result.addError(SchemaValidationResult.errorOf(e, tableMapping));
        }
    }

    /**
     * Validates that the sequences used to generate identity values of the table exist in the database.
     *
     * @param tableMapping      The SQL table mapping from {@link PersistentEntity} to validate
     * @param sequenceNames     The keys of the sequence names existing in the table schema, see {@link SqlIdentifierMatcher#tableKey(String)}
     * @param identifierMatcher The matcher of the mapped names to the database names
     * @param dialectOptions    The dialect options
     * @param result            The validation result collecting the problems found
     * @since 5.3.0
     */
    default void validateSequences(SqlTableMapping tableMapping,
                                   Set<String> sequenceNames,
                                   SqlIdentifierMatcher identifierMatcher,
                                   SqlDialectOptions dialectOptions,
                                   SchemaValidationResult result) {
        Dialect dialect = dialectOptions.dialect();
        for (SqlSequenceMapping sequence : tableMapping.sequences()) {
            if (!SqlSchemaUtils.requiresSequence(sequence, dialect)) {
                continue;
            }
            String sequenceName = SqlSchemaUtils.resolveSequenceName(tableMapping, sequence, dialect);
            if (!sequenceNames.contains(identifierMatcher.mappedTableKey(sequenceName, tableMapping.escape()))) {
                addSequenceNotFoundError(tableMapping, sequence, sequenceName, result);
            }
        }
    }

    /**
     * Validates that the sequences used to generate identity values of the table exist in the database, resolving
     * the sequence references the same way as the database does when executing the inserts. Used when
     * {@link #getSequenceReferenceQuery()} is supported.
     * <p>
     * The generated SQL (the {@code CREATE SEQUENCE} statements and the inserts) renders the sequence references from the
     * declared names, which can contain property placeholders, and the placeholders are only resolved in the rendered SQL.
     * The references are validated the same way: rendered from the declared table mapping, see
     * {@link #getSequenceReference(SqlTableMapping, SqlSequenceMapping, Dialect)}, and then resolved, so that the quoting
     * and the qualification of a sequence are decided by the same rule, on the resolved names, for the schema creation, the inserts
     * and the validation.
     *
     * @param declaredTableMapping The SQL table mapping from {@link PersistentEntity} to validate, with its names as declared,
     *                             before the property placeholders are resolved
     * @param placeholderResolver  Resolves the property placeholders the same way as in the generated SQL
     * @param sequenceExists       Tests whether the resolved sequence reference resolves to an existing sequence
     * @param dialectOptions       The dialect options
     * @param result               The validation result collecting the problems found
     * @since 5.3.0
     */
    default void validateSequenceReferences(SqlTableMapping declaredTableMapping,
                                            UnaryOperator<String> placeholderResolver,
                                            Predicate<String> sequenceExists,
                                            SqlDialectOptions dialectOptions,
                                            SchemaValidationResult result) {
        Dialect dialect = dialectOptions.dialect();
        for (SqlSequenceMapping sequence : declaredTableMapping.sequences()) {
            if (!SqlSchemaUtils.requiresSequence(sequence, dialect)) {
                continue;
            }
            String reference = placeholderResolver.apply(getSequenceReference(declaredTableMapping, sequence, dialect));
            if (!sequenceExists.test(reference)) {
                result.addError(String.format("Expected sequence [%s] for column [%s] in table [%s] not found",
                    placeholderResolver.apply(SqlSchemaUtils.resolveSequenceName(declaredTableMapping, sequence, dialect)),
                    placeholderResolver.apply(sequence.columnName()), placeholderResolver.apply(declaredTableMapping.name())));
            }
        }
    }

    /**
     * Returns the reference to the sequence as written in the SQL of the inserts, rendered from the names of the table
     * mapping as they are.
     *
     * @param tableMapping The SQL table mapping owning the sequence
     * @param sequence The sequence mapping
     * @param dialect The dialect
     * @return The sequence reference
     * @since 5.3.0
     */
    default String getSequenceReference(SqlTableMapping tableMapping, SqlSequenceMapping sequence, Dialect dialect) {
        String sequenceName = SqlSchemaUtils.resolveSequenceName(tableMapping, sequence, dialect);
        String schema = tableMapping.schema();
        return schema == null || schema.isEmpty() ? sequenceName : schema + "." + sequenceName;
    }

    /**
     * Returns the query testing whether a sequence reference, see {@link #getSequenceReference(SqlTableMapping, SqlSequenceMapping, Dialect)},
     * resolves to an existing sequence the same way as the database resolves it in the inserts. The query has a single
     * parameter, the sequence reference, and selects a row when the sequence exists.
     * When supported, the sequences are validated with {@link #validateSequenceReferences(SqlTableMapping, UnaryOperator, Predicate, SqlDialectOptions, SchemaValidationResult)}
     * instead of {@link #getSequenceNamesQuery()}.
     *
     * @return The query or null if not supported
     * @since 5.3.0
     */
    default @Nullable String getSequenceReferenceQuery() {
        return null;
    }

    private static void addSequenceNotFoundError(SqlTableMapping tableMapping,
                                                 SqlSequenceMapping sequence,
                                                 String sequenceName,
                                                 SchemaValidationResult result) {
        result.addError(String.format("Expected sequence [%s] for column [%s] in table [%s] not found",
            sequenceName, sequence.columnName(), tableMapping.name()));
    }

    /**
     * Validates that the JPA unique constraints of the table ({@link SqlTableMapping#uniqueConstraints()}) exist in the database
     * as unique indexes or unique constraints (reported as unique indexes). Missing unique constraints are reported as warnings.
     *
     * @param tableMapping    The SQL table mapping from {@link PersistentEntity} to validate
     * @param tableMetadata   The SQL table metadata from the database, see {@link SqlTableMetadata#getIndexes()}
     * @param result          The validation result collecting the problems found
     * @since 5.3.0
     */
    default void validateUniqueConstraints(SqlTableMapping tableMapping, SqlTableMetadata tableMetadata, SchemaValidationResult result) {
        List<SqlIndexMetadata> indexes = tableMetadata.getIndexes();
        if (indexes == null || tableMetadata.isView()) {
            return;
        }
        SqlIdentifierMatcher matcher = tableMetadata.getIdentifierMatcher();
        for (SqlIndexMapping uniqueConstraint : tableMapping.uniqueConstraints()) {
            Set<String> columns = Arrays.stream(uniqueConstraint.columns())
                .map(column -> matcher.mappedColumnKey(column, tableMapping.escape()))
                .collect(Collectors.toSet());
            // A unique index with expression keys, like (tenant_id, lower(email)), is not unique on its plain columns
            boolean found = indexes.stream().anyMatch(index -> index.unique() && !index.expressions()
                && index.columns().stream().map(matcher::columnKey).collect(Collectors.toSet()).equals(columns));
            if (!found) {
                result.addWarning(String.format("Unique constraint [%s] on columns %s not found in table [%s]",
                    uniqueConstraint.name(), Arrays.toString(uniqueConstraint.columns()), tableMapping.name()));
            }
        }
    }

    /**
     * Returns the query selecting the names of the sequences of a schema. The query has a single parameter, the schema name
     * (the database name for MySQL).
     *
     * @return The query or null if the database doesn't support sequences
     * @since 5.3.0
     */
    default @Nullable String getSequenceNamesQuery() {
        return null;
    }

    /**
     * Returns the query selecting the full type definitions of the schema columns whose type arguments are not reported
     * by the standard metadata (like the vector dimension). The query has a single parameter, the schema name
     * (the database name for MySQL), and selects the table name, the column name and the type definition.
     * <p>
     * The definitions are used to validate the columns mapped with a definition, like {@code VECTOR(3, FLOAT32)}:
     * a different vector dimension or storage is an error, a different element format a warning. The query is only
     * executed when some mapped column of the schema has a definition.
     *
     * @return The query or null if not supported
     * @since 5.3.0
     */
    default @Nullable String getColumnTypeDefinitionsQuery() {
        return null;
    }

    /**
     * Returns the query selecting the primary key columns of all the tables of a schema, so that they are read with a single query
     * instead of a {@link java.sql.DatabaseMetaData#getPrimaryKeys(String, String, String)} call per table (most drivers require the table name).
     * The query has a single parameter, the schema name (the database name for MySQL), and selects the table name,
     * the column name and the column position in the primary key.
     *
     * @return The query or null to read the primary keys per table
     * @since 5.3.0
     */
    default @Nullable String getPrimaryKeysQuery() {
        return null;
    }

    /**
     * Returns the query selecting the index columns of all the tables of a schema, so that they are read with a single query
     * instead of a {@link java.sql.DatabaseMetaData#getIndexInfo(String, String, String, boolean, boolean)} call per table
     * (the drivers require the table name). The query has a single parameter, the schema name (the database name for MySQL),
     * and selects the table name, the index name, whether the index is unique for all the rows (a non-zero number, a partial
     * index with a predicate is not), the column name (null for an expression) and the column position in the index.
     *
     * @return The query or null to read the indexes per table
     * @since 5.3.0
     */
    default @Nullable String getIndexesQuery() {
        return null;
    }

    /**
     * Returns the SQL dialect supported by this validator.
     *
     * @return the supported SQL dialect, never null
     */
     Dialect getSupportedDialect();
}
