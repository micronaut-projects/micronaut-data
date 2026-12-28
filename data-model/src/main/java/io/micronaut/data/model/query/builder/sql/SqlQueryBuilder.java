/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.model.query.builder.sql;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Creator;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.data.annotation.DataAnnotationUtils;
import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.Relation.Kind;
import io.micronaut.data.annotation.search.OracleTextIndex;
import io.micronaut.data.model.runtime.convert.GeometryWktConverter;
import jakarta.persistence.criteria.JoinType;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.util.ArgumentUtils;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.EntityRepresentation;
import io.micronaut.data.annotation.ApproximateSearch;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Join;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.JsonView;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.JsonViewField;
import io.micronaut.data.annotation.JsonViewGenerated;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.QueryHint;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.annotation.Srid;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.annotation.sql.JoinColumn;
import io.micronaut.data.annotation.sql.JoinColumns;
import io.micronaut.data.annotation.sql.SqlMembers;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.MappingException;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.PersistentAssociationPath;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.jpa.criteria.impl.DefaultPersistentPropertyPath;
import io.micronaut.data.model.jpa.criteria.impl.DefaultOrder;
import io.micronaut.data.model.naming.NamingStrategy;
import io.micronaut.data.model.query.JoinPath;
import io.micronaut.data.model.query.builder.QueryOutParameterBinding;
import io.micronaut.data.model.query.builder.QueryParameterBinding;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.runtime.convert.SqlIndexDefinitionProvider;
import io.micronaut.data.model.schema.sql.SqlColumnMapping;
import io.micronaut.data.model.schema.sql.SqlIndexMapping;
import io.micronaut.data.model.schema.sql.SqlJsonViewMapping;
import io.micronaut.data.model.schema.sql.SqlSequenceMapping;
import io.micronaut.data.model.schema.sql.SqlTableDistribution;
import io.micronaut.data.model.schema.sql.SqlTableMapping;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.micronaut.data.annotation.GeneratedValue.Type.AUTO;
import static io.micronaut.data.annotation.GeneratedValue.Type.IDENTITY;
import static io.micronaut.data.annotation.GeneratedValue.Type.SEQUENCE;
import static io.micronaut.data.annotation.GeneratedValue.Type.UUID;

/**
 * Implementation of {@link QueryBuilder} that builds SQL queries.
 *
 * @author graemerocher
 * @author Denis Stepanov
 * @since 1.0.0
 */
@Internal
@SuppressWarnings("FileLength")
public class SqlQueryBuilder extends AbstractSqlLikeQueryBuilder {

    /**
     * The start of an IN expression.
     */
    public static final String DEFAULT_POSITIONAL_PARAMETER_MARKER = "?";

    public static final String STANDARD_FOR_UPDATE_CLAUSE = " FOR UPDATE";
    public static final String SQL_SERVER_FOR_UPDATE_CLAUSE = " WITH (UPDLOCK, ROWLOCK)";

    private static final String VALUE_MEMBER = "value";
    private static final String BLANK_SPACE = " ";
    private static final String INSERT_INTO = "INSERT INTO ";
    private static final String JDBC_REPO_ANNOTATION = "io.micronaut.data.jdbc.annotation.JdbcRepository";
    private static final String DIALECT_ATTR = "dialect";
    private static final String SEARCH_INDEX_SUFFIX = "_search";
    private static final String REFERENCED_COLUMN_NAME = "referencedColumnName";
    // The values of the lock timeout query hint that Hibernate uses for NOWAIT, waiting and SKIP LOCKED
    private static final int LOCK_TIMEOUT_NO_WAIT = 0;
    private static final int LOCK_TIMEOUT_WAIT = -1;
    private static final int LOCK_TIMEOUT_SKIP_LOCKED = -2;
    // PostgreSQL's NAMEDATALEN limit is measured in server-encoding bytes, not Java characters.
    // The server encoding is not available to the builder, so non-ASCII code points use the
    // conservative four-byte UTF-8 maximum when sizing aliases.
    private static final int MAX_POSTGRES_IDENTIFIER_BYTES = 63;
    // FNV-1a 64-bit constants; hashing code points keeps surrogate pairs intact.
    private static final long ALIAS_HASH_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long ALIAS_HASH_PRIME = 0x100000001b3L;
    private static final int ALIAS_HASH_LENGTH = 16;

    private static final String CONSTRAINT_CHECK_TEMPLATE = " CONSTRAINT %s CHECK (%s %s %s)";

    private static final Logger LOG = LoggerFactory.getLogger(SqlQueryBuilder.class);

    // Shared, stateless no-op predicate to avoid per-call allocations in createQueryState().predicate()
    private static final Predicate EMPTY_PREDICATE = new RenderablePredicate() {
        @Override
        void render(StringBuilder query, PropertyParameterCreator propertyParameterCreator) {
            // no-op: intentionally renders nothing
        }

        @Override
        public String toString() {
            return "RenderablePredicate.EMPTY";
        }
    };

    private final Dialect dialect;
    private final SqlDialectOptions dialectOptions;
    private final Map<Dialect, DialectConfig> perDialectConfig = new EnumMap<>(Dialect.class);

    /**
     * Constructor with annotation metadata.
     *
     * @param annotationMetadata The annotation metadata
     */
    @Creator
    public SqlQueryBuilder(AnnotationMetadata annotationMetadata) {
        if (annotationMetadata != null) {
            this.dialect = annotationMetadata
                .enumValue(JDBC_REPO_ANNOTATION, DIALECT_ATTR, Dialect.class)
                .orElseGet(() ->
                    annotationMetadata
                        .enumValue(Repository.class, DIALECT_ATTR, Dialect.class)
                        .orElse(Dialect.ANSI));
            this.dialectOptions = SqlDialectOptions.of(annotationMetadata, dialect);

            AnnotationValue<SqlQueryConfiguration> annotation = annotationMetadata.getAnnotation(SqlQueryConfiguration.class);
            if (annotation != null) {
                List<AnnotationValue<SqlQueryConfiguration.DialectConfiguration>> dialectConfigs = annotation.getAnnotations(AnnotationMetadata.VALUE_MEMBER, SqlQueryConfiguration.DialectConfiguration.class);
                for (AnnotationValue<SqlQueryConfiguration.DialectConfiguration> dialectConfig : dialectConfigs) {
                    dialectConfig.enumValue(DIALECT_ATTR, Dialect.class).ifPresent(aDialect -> {
                        DialectConfig dc = new DialectConfig();
                        perDialectConfig.put(aDialect, dc);
                        dialectConfig.stringValue("positionalParameterFormat").ifPresent(format ->
                            dc.positionalFormatter = format);
                        dialectConfig.stringValue("positionalParameterName").ifPresent(format ->
                            dc.positionalNameFormatter = format);
                        dialectConfig.booleanValue("escapeQueries").ifPresent(escape ->
                            dc.escapeQueries = escape);
                    });

                }
            }
        } else {
            this.dialect = Dialect.ANSI;
            this.dialectOptions = SqlDialectOptions.defaults(dialect);
        }
    }

    /**
     * Default constructor.
     */
    public SqlQueryBuilder() {
        this.dialect = Dialect.ANSI;
        this.dialectOptions = SqlDialectOptions.defaults(dialect);
    }

    /**
     * @param dialect The dialect
     */
    public SqlQueryBuilder(Dialect dialect) {
        this(dialect, null);
    }

    /**
     * @param dialect The dialect
     * @param dialectVersion The target dialect version
     * @since 5.2
     */
    public SqlQueryBuilder(Dialect dialect, @Nullable String dialectVersion) {
        ArgumentUtils.requireNonNull(DIALECT_ATTR, dialect);
        this.dialect = dialect;
        this.dialectOptions = SqlDialectOptions.of(dialect, dialectVersion);
    }

    /**
     * @return The dialect being used by the builder.
     */
    @Override
    public Dialect getDialect() {
        return dialect;
    }

    @Override
    protected boolean supportsNullOrdering() {
        // MySQL and SQL Server have no NULLS FIRST / NULLS LAST syntax
        return dialect != Dialect.MYSQL && dialect != Dialect.SQL_SERVER;
    }

    /**
     * @param requiredVersion The required target dialect version
     * @return Whether the target dialect version meets the requirement
     * @since 5.2
     */
    @Override
    public boolean isDialectVersionAtLeast(String requiredVersion) {
        return dialectOptions.isVersionAtLeast(requiredVersion);
    }

    /**
     * @return The normalized target dialect version, or {@code null} when none is configured.
     * @since 5.2
     */
    @Override
    @Nullable
    public String getDialectVersion() {
        return dialectOptions.version().orElse(null);
    }

    @Override
    protected SqlDialectOptions getDialectOptions() {
        return dialectOptions;
    }

    @Override
    protected boolean shouldEscape(PersistentEntity entity) {
        Boolean shouldEscapeDialect = shouldEscapeDialect(dialect);
        return Objects.requireNonNullElseGet(shouldEscapeDialect, () -> super.shouldEscape(entity));
    }

    @Override
    protected String normalizeAlias(String alias) {
        if (dialect != Dialect.POSTGRES) {
            return alias;
        }
        boolean trailingUnderscore = alias.endsWith("_");
        // Reserve bytes for the separator, fixed-width hash, and preserved trailing underscore.
        int maxPrefixBytes = MAX_POSTGRES_IDENTIFIER_BYTES - ALIAS_HASH_LENGTH - 1
            - (trailingUnderscore ? 1 : 0);
        int totalBytes = 0;
        int prefixBytes = 0;
        int prefixEnd = 0;
        boolean prefixComplete = false;
        long hash = ALIAS_HASH_OFFSET_BASIS;
        int i = 0;
        while (i < alias.length()) {
            int codePoint = alias.codePointAt(i);
            // Be conservative when the PostgreSQL server encoding is unknown: ASCII is one byte,
            // while every non-ASCII code point is counted as the four-byte UTF-8 maximum.
            int codePointLength = codePoint <= 0x7F ? 1 : 4;
            totalBytes += codePointLength;
            if (!prefixComplete) {
                if (prefixBytes + codePointLength <= maxPrefixBytes) {
                    prefixBytes += codePointLength;
                    prefixEnd = i + Character.charCount(codePoint);
                } else {
                    prefixComplete = true;
                }
            }
            // Hash Unicode code points so surrogate pairs are treated as one character.
            hash ^= codePoint;
            hash *= ALIAS_HASH_PRIME;
            i += Character.charCount(codePoint);
        }
        if (totalBytes <= MAX_POSTGRES_IDENTIFIER_BYTES) {
            return alias;
        }

        String hashString = Long.toUnsignedString(hash, 16);
        if (hashString.length() < ALIAS_HASH_LENGTH) {
            hashString = "0".repeat(ALIAS_HASH_LENGTH - hashString.length()) + hashString;
        } else if (hashString.length() > ALIAS_HASH_LENGTH) {
            hashString = hashString.substring(hashString.length() - ALIAS_HASH_LENGTH);
        }
        String prefix = alias.substring(0, prefixEnd);
        String normalized = prefix + "_" + hashString;
        return trailingUnderscore ? normalized + "_" : normalized;
    }

    private @Nullable Boolean shouldEscapeDialect(Dialect dialect) {
        DialectConfig config = perDialectConfig.get(dialect);
        if (config != null && config.escapeQueries != null) {
            return config.escapeQueries;
        }
        return null;
    }

    @Override
    protected String asLiteral(@Nullable Object value) {
        if (dialect == Dialect.SQL_SERVER && value instanceof Boolean vBoolean) {
            return Boolean.TRUE.equals(vBoolean) ? "1" : "0";
        }
        if (dialect == Dialect.ORACLE
            && value instanceof Boolean vBoolean
            && !dialectOptions.isVersionAtLeast(SqlDialectOptions.ORACLE_23_1_0_VERSION)) {
            return vBoolean ? "1" : "0";
        }
        return super.asLiteral(value);
    }

    /**
     * Builds a batch create tables statement. Designed for testing and not production usage. For production a
     * SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param entities the entities
     * @return The table
     */
    @Experimental
    public String buildBatchCreateTableStatement(PersistentEntity... entities) {
        return buildBatchCreateTableStatement(List.of(), entities);
    }

    /**
     * Builds a batch create tables statement. Designed for testing and not production usage. For production a
     * SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param columnDefinitionProviders the list of SqlColumnDefinitionProvider
     * @param entities the entities
     * @return The table
     */
    @Experimental
    public String buildBatchCreateTableStatement(List<DefinitionProvider> columnDefinitionProviders,
                                                 PersistentEntity... entities) {
        return Arrays.stream(entities)
            .flatMap(entity -> Stream.of(buildCreateTableStatements(entity, columnDefinitionProviders)))
            .collect(Collectors.joining(System.lineSeparator()));
    }

    /**
     * Builds a batch create tables statement with the given options. Designed for testing and not production usage. For production a
     * SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param columnDefinitionProviders the list of SqlColumnDefinitionProvider
     * @param options the options of the created schema objects
     * @param entities the entities
     * @return The table
     * @since 5.3.0
     */
    @Experimental
    public String buildBatchCreateTableStatement(List<DefinitionProvider> columnDefinitionProviders,
                                                 SqlSchemaCreateOptions options,
                                                 PersistentEntity... entities) {
        return Arrays.stream(entities)
            .flatMap(entity -> Stream.of(buildCreateTableStatements(entity, columnDefinitionProviders, options)))
            .collect(Collectors.joining(System.lineSeparator()));
    }

    /**
     * Builds a batch drop tables statement. Designed for testing and not production usage. For production a
     * SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param entities the entities
     * @return The table
     */
    @Experimental
    public String buildBatchDropTableStatement(PersistentEntity... entities) {
        return Arrays.stream(entities).flatMap(entity -> Stream.of(buildDropTableStatements(entity)))
            // The statements are executed together: each one needs to be terminated
            .map(sql -> sql.endsWith(";") ? sql : sql + ";")
            .collect(Collectors.joining("\n"));
    }

    /**
     * Builds the drop table statement. Designed for testing and not production usage. For production a
     * SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param entity The entity
     * @return The tables for the give entity
     */
    @Experimental
    public String[] buildDropTableStatements(PersistentEntity entity) {
        List<String> dropStatements = new ArrayList<>();
        if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
            String sql = "DROP VIEW " + ifExists() + getTableName(entity);
            dropStatements.add(sql);
            return dropStatements.toArray(new String[0]);
        }
        String tableName = getTableName(entity);
        boolean escape = shouldEscape(entity);
        String sql = "DROP TABLE " + ifExists() + tableName;
        Collection<Association> foreignKeyAssociations = SqlQueryBuilderUtils.getJoinTableAssociations(entity);
        for (Association association : foreignKeyAssociations) {
            AnnotationMetadata associationMetadata = association.getAnnotationMetadata();
            NamingStrategy namingStrategy = getNamingStrategy(entity);
            String joinTableName = associationMetadata
                .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "name")
                .orElseGet(() ->
                    getMappedName(namingStrategy, association));
            dropStatements.add("DROP TABLE " + ifExists() + (escape ? quote(joinTableName, true) : joinTableName) + ";");
        }

        dropStatements.add(sql);
        return dropStatements.toArray(new String[0]);
    }

    /**
     * Builds a join table insert statement for a given entity and association.
     *
     * @param entity      The entity
     * @param association The association
     * @return The join table insert statement
     */

    public String buildJoinTableInsert(PersistentEntity entity,  Association association) {
        if (!isForeignKeyWithJoinTable(association)) {
            throw new IllegalArgumentException("Join table inserts can only be built for foreign key associations that are mapped with a join table.");
        }
        Optional<Association> inverseSide = association.getInverseSide().map(Function.identity());
        Association owningAssociation = inverseSide.orElse(association);
        AnnotationMetadata annotationMetadata = owningAssociation.getAnnotationMetadata();
        NamingStrategy namingStrategy = getNamingStrategy(entity);
        String joinTableName = annotationMetadata
            .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "name")
            .orElseGet(() ->
                getMappedName(namingStrategy, association));
        joinTableName = quote(joinTableName, true);
        String joinTableSchema = annotationMetadata
            .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, SqlMembers.SCHEMA)
            .orElse(SqlQueryBuilderUtils.getSchemaName(entity));
        if (StringUtils.isNotEmpty(joinTableSchema)) {
            joinTableSchema = quote(joinTableSchema, true);
            joinTableName = joinTableSchema + DOT + joinTableName;
        }
        List<String> leftJoinColumns = SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata,
            true, entity, namingStrategy);
        List<String> rightJoinColumns = SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata,
            false, association.getAssociatedEntity(), namingStrategy);
        boolean escape = shouldEscape(entity);
        String columns = Stream.concat(leftJoinColumns.stream(), rightJoinColumns.stream())
            .map(columnName -> escape ? quote(columnName) : columnName)
            .collect(Collectors.joining(","));
        String placeholders = IntStream.range(0, leftJoinColumns.size() + rightJoinColumns.size()).mapToObj(i -> formatParameter(i + 1).toString()).collect(Collectors.joining(","));
        return INSERT_INTO + joinTableName + " (" + columns + ") VALUES (" + placeholders + ")";
    }

    /**
     * Is the given association a foreign key reference that requires a join table.
     *
     * @param association The association.
     * @return True if it is.
     */
    public static boolean isForeignKeyWithJoinTable(Association association) {
        return SqlQueryBuilderUtils.isForeignKeyWithJoinTable(association);
    }

    /**
     * Builds a set of {@code CREATE TABLE} statements for the given entity.
     * <p>
     * This method is {@code public} and the class is non-final; therefore it can be overridden.
     * If you override it, ensure you preserve the following behavior expected by callers:
     * <ul>
     *     <li>Return a non-null {@code String[]} containing SQL statements in execution order.</li>
     *     <li>Respect the current {@link #getDialect()} and escaping rules (see {@link #shouldEscape(PersistentEntity)}).</li>
     *     <li>Keep special handling for {@link JsonView} entities (Oracle-only) consistent with the base implementation.</li>
     * </ul>
     *
     * @param entity The entity
     * @return The {@code CREATE TABLE} statements
     */
    @Experimental
    public String[] buildCreateTableStatements(PersistentEntity entity) {
        return buildCreateTableStatements(entity, List.of());
    }

    /**
     * Builds a set of {@code CREATE TABLE} statements for the given entity.
     *
     * @param entity The entity
     * @param definitionProviders The definition providers
     * @return The {@code CREATE TABLE} statements
     */
    @Experimental
    public String[] buildCreateTableStatements(PersistentEntity entity, List<DefinitionProvider> definitionProviders) {
        return buildCreateTableStatements(entity, definitionProviders, SqlSchemaCreateOptions.DEFAULT);
    }

    /**
     * Builds a set of {@code CREATE TABLE} statements for the given entity with the given options.
     *
     * @param entity The entity
     * @param definitionProviders The definition providers
     * @param options The options of the created schema objects
     * @return The {@code CREATE TABLE} statements
     * @since 5.3.0
     */
    @Experimental
    public String[] buildCreateTableStatements(PersistentEntity entity, List<DefinitionProvider> definitionProviders, SqlSchemaCreateOptions options) {
        List<String> createStatements = new ArrayList<>();
        if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
            if (dialect != Dialect.ORACLE) {
                LOG.error("JSON View is not supported for dialect " + dialect);
                return StringUtils.EMPTY_STRING_ARRAY;
            }
            addJsonViewCreateStatement(createStatements, entity);
            return createStatements.toArray(new String[0]);
        }
        boolean escape = shouldEscape(entity);
        String schema = SqlQueryBuilderUtils.getSchemaName(entity);
        if (StringUtils.isNotEmpty(schema)) {
            createStatements.add(createSchemaStatement(schema, escape, true));
        }
        if (isSearchableJsonEntity(entity)) {
            addJsonEntityCreateStatements(createStatements, createStatements, entity);
            return createStatements.toArray(new String[0]);
        }
        List<SqlTableMapping> tables = SqlSchemaUtils.getSqlTableMappings(definitionProviders, entity, getDialect());
        assert CollectionUtils.isNotEmpty(tables);

        for (SqlTableMapping table : tables) {
            SqlTableMapping createdTable = createdTable(table, options);
            addTableCreateStatements(createStatements, createdTable, schema, escape);
            addOptionalStatements(createStatements, createdTable, escape, options);
        }
        for (SqlTableMapping table : tables) {
            createSearchIndexStatement(entity, table, schema, escape, createStatements);
        }

        return createStatements.toArray(new String[0]);
    }

    /**
     * Builds the {@code CREATE TABLE} statements of a table mapping, for tables that are not the table of a single
     * entity, such as the edge tables of a property graph.
     *
     * @param table The table
     * @return The statements, in execution order
     * @since 5.3.0
     */
    @Internal
    public String[] buildCreateTableStatements(SqlTableMapping table) {
        List<String> createStatements = new ArrayList<>();
        Boolean shouldEscapeDialect = shouldEscapeDialect(dialect);
        boolean escape = Objects.requireNonNullElseGet(shouldEscapeDialect, table::escape);
        addTableCreateStatements(createStatements, table, table.schema(), escape);
        return createStatements.toArray(new String[0]);
    }

    /**
     * Builds the create table statements for a collection of entities. Designed for testing and not production usage. For production a
     * SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param entities The collection of entities
     * @return The tables for the given entities
     */
    @Experimental
    public final String[] buildCreateTableStatements(PersistentEntity... entities) {
        return buildCreateTableStatements(entities, getDialect());
    }

    @Experimental
    public final String[] buildCreateTableStatements(PersistentEntity[] entities, Dialect dialect) {
        return buildCreateTableStatements(List.of(), entities, dialect);
    }

    /**
     * Builds the create table statements for a collection of entities.
     *
     * @param definitionProviders The definition providers
     * @param entities The collection of entities
     * @param dialect The dialect
     * @return The tables for the given entities
     */
    @Experimental
    public final String[] buildCreateTableStatements(List<DefinitionProvider> definitionProviders,
                                                     PersistentEntity[] entities,
                                                     Dialect dialect) {
        return buildCreateTableStatements(definitionProviders, entities, dialect, SqlSchemaCreateOptions.DEFAULT);
    }

    /**
     * Builds the create table statements for a collection of entities with the given options. Designed for testing and not production usage.
     * For production a SQL migration tool such as Flyway or Liquibase is recommended.
     *
     * @param definitionProviders The definition providers
     * @param entities The collection of entities
     * @param dialect The dialect
     * @param options The options of the created schema objects
     * @return The tables for the given entities
     * @since 5.3.0
     */
    @Experimental
    public final String[] buildCreateTableStatements(List<DefinitionProvider> definitionProviders,
                                                     PersistentEntity[] entities,
                                                     Dialect dialect,
                                                     SqlSchemaCreateOptions options) {
        Map<String, SqlTableMapping> sqlTableMappingByTableName = CollectionUtils.newLinkedHashMap(entities.length);
        // Entity can generate indexes, sequences, join tables so need some longer map
        List<String> createStatements = new ArrayList<>(entities.length * 5);
        List<String> jsonViewCreateStatements = new ArrayList<>(entities.length);
        List<String> searchIndexStatements = new ArrayList<>(2);
        for (PersistentEntity entity : entities) {
            String schema = SqlQueryBuilderUtils.getSchemaName(entity);
            boolean escape = shouldEscape(entity);
            if (addJsonViewCreateStatements(entity, dialect, jsonViewCreateStatements)) {
                continue;
            }
            if (StringUtils.isNotEmpty(schema)) {
                addToCollectionIfNotContains(createStatements, createSchemaStatement(schema, escape, false));
            }
            if (isSearchableJsonEntity(entity)) {
                addJsonEntityCreateStatements(createStatements, searchIndexStatements, entity);
                continue;
            }
            List<SqlTableMapping> tables = SqlSchemaUtils.getSqlTableMappings(definitionProviders, entity, dialect);
            for (SqlTableMapping table : tables) {
                addTable(table, sqlTableMappingByTableName);
                Boolean shouldEscapeDialect = shouldEscapeDialect(dialect);
                createSearchIndexStatement(entity, table, schema, Objects.requireNonNullElseGet(shouldEscapeDialect, table::escape), searchIndexStatements);
            }
        }

        // A child table of a sharded table family needs its root table to exist
        List<SqlTableMapping> orderedTables = sqlTableMappingByTableName.values().stream()
            .sorted(Comparator.comparing(table -> table.distribution() != null && table.distribution().parent() != null))
            .toList();
        for (SqlTableMapping table : orderedTables) {
            Boolean shouldEscapeDialect = shouldEscapeDialect(dialect);
            boolean escape = Objects.requireNonNullElseGet(shouldEscapeDialect, table::escape);
            SqlTableMapping createdTable = createdTable(table, options);
            addTableCreateStatements(createStatements, createdTable, createdTable.schema(), escape);
            addOptionalStatements(createStatements, createdTable, escape, options);
        }
        createStatements.addAll(searchIndexStatements);

        createStatements.addAll(jsonViewCreateStatements);
        if (needsVectorExtension(dialect, entities)) {
            // pgvector's type must exist before a table with a vector column; the statement is a no-op once installed
            createStatements.add(0, "CREATE EXTENSION IF NOT EXISTS vector;");
        }
        return createStatements.toArray(new String[0]);
    }

    /**
     * @return The table as it is created: with the unique constraints, a declared index on their columns is created unique
     * and all the unique indexes of a sharded table must contain the sharding key
     */
    private static SqlTableMapping createdTable(SqlTableMapping table, SqlSchemaCreateOptions options) {
        if (!options.uniqueConstraints()) {
            return table;
        }
        SqlTableMapping createdTable = SqlSchemaUtils.withUniqueConstraintIndexes(table);
        SqlSchemaUtils.checkShardedUniqueIndexes(createdTable);
        return createdTable;
    }

    /**
     * Adds the statements of the optional schema objects of the table enabled by the options: the JPA unique constraints
     * ({@code @Column(unique = true)} and {@code @Table(uniqueConstraints = ...)}) as unique indexes, after the table indexes.
     * The table is the one returned by {@link SqlSchemaUtils#withUniqueConstraintIndexes(SqlTableMapping)}, a unique
     * constraint on the columns of a declared index has made that index unique.
     */
    private void addOptionalStatements(List<String> createStatements, SqlTableMapping table, boolean escape, SqlSchemaCreateOptions options) {
        if (!options.uniqueConstraints() || table.uniqueConstraints().isEmpty()) {
            return;
        }
        String tableName = getObjectName(table.schema(), table.name(), escape, true);
        Set<String> reservableColumns = table.columns().stream().filter(SqlColumnMapping::isReservable)
            .map(SqlColumnMapping::getName).collect(Collectors.toSet());
        for (SqlIndexMapping uniqueConstraint : table.uniqueConstraints()) {
            for (String column : uniqueConstraint.columns()) {
                if (reservableColumns.contains(column)) {
                    throw new MappingException("@Reservable column [" + column + "] of table [" + table.name() + "] cannot be indexed");
                }
            }
            String indexName = createIndexName(table, uniqueConstraint, escape);
            addToCollectionIfNotContains(createStatements, createIndexStatement(table, uniqueConstraint, indexName, tableName, escape));
        }
    }

    /**
     * Adds the view of a {@link JsonView} entity, which has no table of its own.
     *
     * @return Whether the entity is a JSON view, handled or unsupported, so the caller skips it
     */
    private boolean addJsonViewCreateStatements(PersistentEntity entity, Dialect dialect, List<String> jsonViewCreateStatements) {
        if (!entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
            return false;
        }
        if (dialect != Dialect.ORACLE) {
            LOG.error("JSON View is not supported for dialect " + dialect);
        } else {
            addJsonViewCreateStatement(jsonViewCreateStatements, entity);
        }
        return true;
    }

    private static boolean needsVectorExtension(Dialect dialect, PersistentEntity[] entities) {
        return dialect == Dialect.POSTGRES && Arrays.stream(entities).anyMatch(SqlQueryBuilder::hasVectorProperty);
    }

    private static boolean hasVectorProperty(PersistentEntity entity) {
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property.isAssignable(Vector.class)) {
                return true;
            }
        }
        return false;
    }

    private Optional<PersistentEntity> getJsonViewEntity(@NonNull PersistentEntity entity) {
        if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
            return entity.getAnnotationMetadata().classValue(JsonView.class, "entity").map(c -> PersistentEntity.of(c));
        }
        return Optional.empty();
    }

    private Optional<PersistentEntity> getJsonSubViewEntity(@NonNull PersistentEntity entity) {
        if (entity.getAnnotationMetadata().hasAnnotation(JsonSubView.class)) {
            return entity.getAnnotationMetadata().classValue(JsonSubView.class, "entity").map(c -> PersistentEntity.of(c));
        }
        return Optional.empty();
    }

    private JsonView.Operation[] getViewSupportedOperations(@NonNull PersistentEntity entity) {
        JsonView.Operation[] operations;
        if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
            operations = entity.getAnnotationMetadata().enumValues(JsonView.class, "operations", JsonView.Operation.class);
        } else {
            operations = entity.getAnnotationMetadata().enumValues(JsonSubView.class, "operations", JsonView.Operation.class);
        }
        if (operations.length == 0) {
            return JsonView.Operation.values();
        }
        return operations;
    }

    private void addJsonViewCreateStatement(List<String> createStatements, PersistentEntity viewEntity) {
        Optional<PersistentEntity> entityOptional = getJsonViewEntity(viewEntity);
        if (entityOptional.isEmpty()) {
            return;
        }
        PersistentEntity entity = entityOptional.get();
        // Named like the queries and the DROP statement name the view: with its schema, and quoted unless escaping is off
        StringBuilder sb = new StringBuilder("CREATE OR REPLACE JSON RELATIONAL DUALITY VIEW ")
            .append(getTableName(viewEntity))
            .append(AS_CLAUSE)
            .append(SELECT_JSON_CLAUSE)
            .append(OPEN_CURLY_BRACKET);
        createJsonViewQuery(sb, viewEntity, entity, true, true);
        createStatements.add(sb.toString());
    }

    private boolean isFlexColumn(PersistentProperty column) {
        AnnotationMetadata annotationMetadata = column.getAnnotationMetadata();
        return annotationMetadata.hasAnnotation(JsonAnyGetter.class) || annotationMetadata.hasAnnotation(JsonAnySetter.class);
    }

    // deleteAllowed is false where the table can't take the DELETE annotation even when the view declares it
    private void createJsonViewQuery(StringBuilder sb, PersistentEntity viewEntity, PersistentEntity entity, boolean isTopLevel, boolean deleteAllowed) {
        String alias = entity.getAliasName();

        List<PersistentProperty> allColumns = (List<PersistentProperty>) viewEntity.getPersistentProperties();
        List<PersistentProperty> columns = allColumns.stream().filter(column -> column.getDataType() != DataType.OBJECT || isFlexColumn(column)).toList();

        appendJsonViewIdentities(sb, viewEntity, entity, alias, columns, isTopLevel);

        Iterator<PersistentProperty> it = columns.iterator();
        while (it.hasNext()) {
            createJsonViewColumnQuery(sb, it.next(), entity, alias, List.of());
            if (it.hasNext()) {
                sb.append(COMMA)
                    .append(SPACE);
            }
        }
        Class<? extends Annotation> viewAnnotation = viewEntity.getAnnotationMetadata().hasAnnotation(JsonView.class) ? JsonView.class : JsonSubView.class;
        appendJsonViewHiddenFields(sb, viewEntity, viewAnnotation, entity, alias);
        sb.append(CLOSE_CURLY_BRACKET)
            .append(FROM_CLAUSE)
            .append(getTableName(entity))
            .append(SPACE)
            .append(alias);
        appendJsonViewTableAnnotations(sb, viewEntity, viewAnnotation, deleteAllowed);
        if (isTopLevel) {
            viewEntity.getAnnotationMetadata().stringValue(JsonView.class, "where").ifPresent(where ->
                sb.append(WHERE_CLAUSE)
                    .append(where.replaceAll(ALIAS_REPLACE_QUOTED, alias + DOT))
                    .append(" WITH CHECK OPTION")
            );
        }
    }

    // Appends the id fields of a view or sub view, each followed by a comma when more fields come after it
    private void appendJsonViewIdentities(StringBuilder sb,
                                          PersistentEntity viewEntity,
                                          PersistentEntity entity,
                                          String alias,
                                          List<PersistentProperty> columns,
                                          boolean isTopLevel) {
        Iterator<PersistentProperty> it = viewEntity.getIdentityProperties().iterator();
        while (it.hasNext()) {
            PersistentProperty identity = it.next();
            String viewPropertyName = identity.getAnnotationMetadata().stringValue(SERDE_CONFIG_ANNOTATION, "property")
                .orElse(identity.getAnnotationMetadata().stringValue(JSON_PROPERTY_ANNOTATION)
                    .orElse(identity.getName()));
            if (!identity.getAnnotationMetadata().hasAnnotation(MappedProperty.class)
                && identity.getAnnotationMetadata().hasAnnotation(EmbeddedId.class)) {
                processEmbeddedIdPropertyForJsonView(sb, entity, identity, alias, it, columns, isTopLevel);
                continue;
            }
            String column = Objects.requireNonNullElse(jsonViewColumnName(identity, viewPropertyName, entity, List.of()), "");
            sb.append("'")
                .append(viewPropertyName)
                .append("': ")
                .append(jsonViewColumn(alias, column, entity));
            if (it.hasNext() || !columns.isEmpty()) {
                sb.append(COMMA)
                    .append(SPACE);
            }
        }
    }

    // Appends the hidden fields of a view or sub view, each preceded by a comma
    private void appendJsonViewHiddenFields(StringBuilder sb,
                                            PersistentEntity viewEntity,
                                            Class<? extends Annotation> viewAnnotation,
                                            PersistentEntity entity,
                                            String alias) {
        for (String hiddenPropertyName : viewEntity.getAnnotationMetadata().stringValues(viewAnnotation, "hidden")) {
            PersistentProperty hiddenProperty = entity.getPropertyByName(hiddenPropertyName);
            if (hiddenProperty == null) {
                throw new IllegalStateException("Hidden field [" + hiddenPropertyName + "] of JSON view " + viewEntity.getName() + " is not a property of entity " + entity.getName());
            }
            sb.append(COMMA)
                .append(SPACE)
                .append("'")
                .append(hiddenPropertyName)
                .append("': ")
                .append(jsonViewColumn(alias, hiddenProperty.getPersistedName(), entity))
                .append(" HIDDEN");
        }
    }

    // Appends the WITH clause of a table in a view: the declared operations and NOCHECK
    // deleteAllowed is false where the table can't take the DELETE annotation even when the view declares it
    private void appendJsonViewTableAnnotations(StringBuilder sb,
                                                PersistentEntity viewEntity,
                                                Class<? extends Annotation> viewAnnotation,
                                                boolean deleteAllowed) {
        StringBuilder tableAnnotations = new StringBuilder();
        for (JsonView.Operation operation: getViewSupportedOperations(viewEntity)) {
            if (operation != JsonView.Operation.DELETE || deleteAllowed) {
                tableAnnotations.append(operation).append(SPACE);
            }
        }
        if (!viewEntity.getAnnotationMetadata().booleanValue(viewAnnotation, "etagCheck").orElse(true)) {
            tableAnnotations.append("NOCHECK ");
        }
        // Oracle rejects a WITH that has no annotation after it
        if (!tableAnnotations.isEmpty()) {
            sb.append(WITH_CLAUSE).append(tableAnnotations);
        }
    }

    // A column of the entity's table as the view reads it: after the alias of the table, and quoted like schema
    // generation quotes it, so that names such as reserved words work
    private String jsonViewColumn(String alias, String column, PersistentEntity entity) {
        return alias + DOT + (shouldEscape(entity) ? quote(column) : column);
    }

    // The column a property of a view or sub view reads: the one its @MappedProperty names, otherwise the column of the
    // entity property at the same path, named like schema generation names it, by the entity's naming strategy and with
    // the prefix of the embedded objects on the path. The processor adds @MappedProperty without a name to most
    // properties, so only a name given to it counts.
    // embeddedPath has the names of the embedded properties that contain the property, from the entity down
    private @Nullable String jsonViewColumnName(PersistentProperty viewProperty,
                                                String jsonPropertyName,
                                                PersistentEntity entity,
                                                List<String> embeddedPath) {
        AnnotationMetadata annotationMetadata = viewProperty.getAnnotationMetadata();
        if (annotationMetadata.stringValue(MappedProperty.class).filter(StringUtils::isNotEmpty).isPresent()) {
            return viewProperty.getPersistedName();
        }
        PersistentPropertyPath entityPath = entityPropertyPath(entity, embeddedPath, viewProperty.getName());
        if (entityPath == null) {
            entityPath = entityPropertyPath(entity, embeddedPath, jsonPropertyName);
        }
        if (entityPath != null) {
            return getMappedName(entity.getNamingStrategy(), entityPath);
        }
        return annotationMetadata.hasAnnotation(MappedProperty.class) ? viewProperty.getPersistedName() : null;
    }

    // The entity property at the same path as the view property. A view can group properties into embedded objects that
    // the entity doesn't have: those levels are not on the entity's path, the levels the entity has are.
    private static @Nullable PersistentPropertyPath entityPropertyPath(PersistentEntity entity, List<String> embeddedPath, String propertyName) {
        List<String> path = new ArrayList<>(embeddedPath.size() + 1);
        PersistentEntity owner = entity;
        for (String embeddedName : embeddedPath) {
            if (owner.getPropertyByName(embeddedName) instanceof Association association && association.isEmbedded()) {
                path.add(embeddedName);
                owner = association.getAssociatedEntity();
            }
        }
        path.add(propertyName);
        return entity.getPropertyPath(path.toArray(new String[0]));
    }

    private void createJsonViewColumnQuery(StringBuilder sb,
                                           PersistentProperty column,
                                           PersistentEntity entity,
                                           String alias,
                                           List<String> embeddedPath) {
        AnnotationMetadata annotationMetadata = column.getAnnotationMetadata();
        String columnPropertyName = annotationMetadata.stringValue(SERDE_CONFIG_ANNOTATION, "property")
            .orElse(annotationMetadata.stringValue(JSON_PROPERTY_ANNOTATION)
                .orElse(column.getName()));
        if (column instanceof Association association) {
            processAssociation(sb, association, entity, columnPropertyName, embeddedPath);
        } else if (annotationMetadata.hasAnnotation(JsonViewGenerated.class)) {
            createJsonViewGeneratedColumnQuery(sb, column, columnPropertyName, alias);
        } else if (column.getDataType() != DataType.OBJECT) {
            String entityColumn = jsonViewColumnName(column, columnPropertyName, entity, embeddedPath);
            if (entityColumn == null) {
                return;
            }
            sb.append("'")
                .append(columnPropertyName)
                .append("': ")
                .append(jsonViewColumn(alias, entityColumn, entity));
            appendJsonViewFieldAnnotations(sb, annotationMetadata);
        } else {
            if (isFlexColumn(column)) {
                String entityColumn = Objects.requireNonNullElse(
                    jsonViewColumnName(column, columnPropertyName, entity, embeddedPath), column.getPersistedName());
                sb.append(jsonViewColumn(alias, entityColumn, entity))
                    .append(AS_CLAUSE)
                    .append(FLEX_COLUMN);
            }
        }
    }

    /**
     * Appends the {@code WITH NOUPDATE} and {@code NOCHECK} annotations of a {@link JsonViewField}.
     */
    private static void appendJsonViewFieldAnnotations(StringBuilder sb, AnnotationMetadata annotationMetadata) {
        boolean updatable = annotationMetadata.booleanValue(JsonViewField.class, "updatable").orElse(true);
        boolean etagCheck = annotationMetadata.booleanValue(JsonViewField.class, "etagCheck").orElse(true);
        if (updatable && etagCheck) {
            return;
        }
        sb.append(WITH_CLAUSE.stripTrailing());
        if (!updatable) {
            sb.append(" NOUPDATE");
        }
        if (!etagCheck) {
            sb.append(" NOCHECK");
        }
    }

    private void createJsonViewGeneratedColumnQuery(StringBuilder sb, PersistentProperty column, String columnPropertyName, String alias) {
        AnnotationMetadata annotationMetadata = column.getAnnotationMetadata();
        String path = annotationMetadata.stringValue(JsonViewGenerated.class, "path").orElse(null);
        String sql = annotationMetadata.stringValue(JsonViewGenerated.class, "sql").orElse(null);
        if ((path == null) == (sql == null)) {
            throw new IllegalStateException("Generated field [" + column.getName() + "] of JSON view " + column.getOwner().getName() + " must specify exactly one of path or sql");
        }
        sb.append("'")
            .append(columnPropertyName)
            .append("': GENERATED USING ");
        if (path != null) {
            sb.append("PATH '")
                .append(path.replace("'", "''"))
                .append("'");
        } else {
            sb.append(OPEN_BRACKET)
                .append(sql.replaceAll(ALIAS_REPLACE_QUOTED, alias + DOT))
                .append(CLOSE_BRACKET);
        }
    }

    // embeddedPath has the names of the embedded properties that contain this one, which the columns of its properties are named after
    private String createJsonEmbeddedProperties(PersistentEntity entity, Association association, List<String> embeddedPath) {
        PersistentEntity embedded = association.getAssociatedEntity();
        List<String> propertiesPath = new ArrayList<>(embeddedPath);
        propertiesPath.add(association.getName());
        StringBuilder sb = new StringBuilder();
        Iterator<PersistentProperty> properties = ((Collection<PersistentProperty>) embedded.getPersistentProperties()).iterator();
        while (properties.hasNext()) {
            createJsonViewColumnQuery(sb, properties.next(), entity, entity.getAliasName(), propertiesPath);
            if (properties.hasNext()) {
                sb.append(COMMA).append(SPACE);
            }
        }
        return sb.toString();
    }

    private String createJsonSubViewQuery(Association association) {
        PersistentEntity associatedViewEntity = association.getAssociatedEntity();
        Optional<PersistentEntity> associatedEntityOptional = getJsonSubViewEntity(associatedViewEntity);
        if (associatedEntityOptional.isEmpty()) {
            throw new IllegalStateException("Associated entity not found, set the entity field inside @JsonSubView annotation.");
        }
        PersistentEntity associatedEntity = associatedEntityOptional.get();
        StringBuilder sb = new StringBuilder(SELECT_JSON_CLAUSE).append(OPEN_CURLY_BRACKET);
        createJsonViewQuery(sb, associatedViewEntity, associatedEntity, false, true);

        PersistentEntity associationOwner = association.getOwner();
        PersistentEntity associationOwnerEntity = null;
        if (associationOwner.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
            Optional<PersistentEntity> associationOwnerEntityOptional = getJsonViewEntity(associationOwner);
            if (associationOwnerEntityOptional.isPresent()) {
                associationOwnerEntity = associationOwnerEntityOptional.get();
            }
        } else {
            Optional<PersistentEntity> associationOwnerEntityOptional = getJsonSubViewEntity(associationOwner);
            if (associationOwnerEntityOptional.isPresent()) {
                associationOwnerEntity = associationOwnerEntityOptional.get();
            }
        }

        if (associationOwnerEntity == null) {
            return "";
        }
        PersistentAssociationPath joinAssociationPath = createAssociationPath(associationOwnerEntity, association);
        QueryState queryState = createQueryState(associatedViewEntity);
        buildJoin(null, sb, queryState, joinAssociationPath, associationOwnerEntity, associatedEntity.getAliasName(), associationOwnerEntity.getAliasName());
        return sb.toString();
    }

    private void processEmbeddedIdPropertyForJsonView(StringBuilder sb, PersistentEntity entity, PersistentProperty identity, String alias, Iterator<PersistentProperty> it, List<PersistentProperty> columns, boolean isTopLevel) {
        if (isTopLevel) {
            sb.append("'_id': {");
        }
        // The same fields and columns as validated, see SqlSchemaUtils.getSqlJsonViewMapping
        Iterator<Map.Entry<String, String>> idColumns = SqlSchemaUtils.jsonViewEmbeddedIdColumns(entity, identity).entrySet().iterator();
        while (idColumns.hasNext()) {
            Map.Entry<String, String> idColumn = idColumns.next();
            sb.append("'")
                .append(idColumn.getKey())
                .append("': ")
                .append(jsonViewColumn(alias, idColumn.getValue(), entity));
            if (idColumns.hasNext()) {
                sb.append(COMMA)
                    .append(SPACE);
            }
        }
        if (isTopLevel) {
            sb.append('}');
        }
        if (it.hasNext() || !columns.isEmpty()) {
            sb.append(COMMA)
                .append(SPACE);
        }
    }

    private void processAssociation(StringBuilder sb,
                                    Association association,
                                    PersistentEntity entity,
                                    String columnPropertyName,
                                    List<String> embeddedPath) {
        Relation.Kind kind = association.getKind();
        Optional<PersistentEntity> associatedEntityOptional = getJsonSubViewEntity(association.getAssociatedEntity());
        if (kind != Kind.EMBEDDED && associatedEntityOptional.isEmpty()) {
            throw new IllegalStateException("Associated entity not found, set the entity field inside @JsonSubView annotation of " + association.getAssociatedEntity().getName());
        }
        switch (kind) {
            case ONE_TO_ONE, MANY_TO_ONE -> {
                if (association.getAnnotationMetadata().hasAnnotation(JsonUnwrapped.class)) {
                    sb.append("UNNEST ")
                        .append(OPEN_BRACKET)
                        .append(createJsonSubViewQuery(association))
                        .append(CLOSE_BRACKET);
                } else {
                    sb.append("'")
                        .append(columnPropertyName)
                        .append("': ")
                        .append(OPEN_BRACKET)
                        .append(createJsonSubViewQuery(association))
                        .append(CLOSE_BRACKET);
                }
            }
            case EMBEDDED -> {
                if (association.getAnnotationMetadata().hasAnnotation(JsonUnwrapped.class)) {
                    sb.append(createJsonEmbeddedProperties(entity, association, embeddedPath));
                } else {
                    sb.append("'")
                        .append(columnPropertyName)
                        .append("': ")
                        .append(OPEN_BRACKET)
                        .append("JSON ")
                        .append(OPEN_CURLY_BRACKET)
                        .append(createJsonEmbeddedProperties(entity, association, embeddedPath))
                        .append(CLOSE_CURLY_BRACKET)
                        .append(CLOSE_BRACKET);
                }
            }
            case ONE_TO_MANY, MANY_TO_MANY -> {
                PersistentEntity associatedEntity = associatedEntityOptional.get();
                Association entityAssociation = createAssociationPath(entity, association).getAssociation();
                // A sub view can also map the join table itself as an entity, then the join table is the array
                if (readsJoinTable(entityAssociation)
                    && entityAssociation.getAssociatedEntity().getName().equals(associatedEntity.getName())) {
                    appendJoinTableArray(sb, association, entityAssociation, entity, associatedEntity, columnPropertyName);
                } else {
                    sb.append("'")
                        .append(columnPropertyName)
                        .append("': [")
                        .append(createJsonSubViewQuery(association))
                        .append("]");
                }
            }
            default -> {
                throw new IllegalStateException("Unsupported relation type");
            }
        }
    }

    // Whether the association goes through a join table: it owns one, or it is the mappedBy side of a many-to-many
    // whose other side owns one
    private static boolean readsJoinTable(Association association) {
        if (SqlQueryBuilderUtils.isForeignKeyWithJoinTable(association)) {
            return true;
        }
        return association.getKind() == Relation.Kind.MANY_TO_MANY
            && association.getInverseSide().map(SqlQueryBuilderUtils::isForeignKeyWithJoinTable).orElse(false);
    }

    // Appends a to-many association that goes through a join table as an array with one element per join table row.
    // Each level of a duality view reads one table, so the join table needs a level of its own. UNNEST keeps that
    // level out of the document, so each element holds the fields of the associated row.
    // The associated table is nested as a single object, and Oracle rejects the DELETE annotation on such a table
    // unless a foreign key links it to its parent (ORA-42693, since 23.26.4). The generated schema has no foreign
    // keys, so the associated table never gets DELETE.
    private void appendJoinTableArray(StringBuilder sb,
                                      Association association,
                                      Association entityAssociation,
                                      PersistentEntity entity,
                                      PersistentEntity associatedEntity,
                                      String columnPropertyName) {
        Optional<Association> inverseSide = entityAssociation.getInverseSide().map(Function.identity());
        Association owningAssociation = inverseSide.orElse(entityAssociation);
        boolean isAssociationOwner = inverseSide.isEmpty();
        // Name the join table and its columns like schema generation does, with the naming strategy of the entity
        // that owns the join table, and the id columns of each entity with that entity's own naming strategy
        NamingStrategy joinTableNamingStrategy = owningAssociation.getOwner().getNamingStrategy();
        AnnotationMetadata annotationMetadata = owningAssociation.getAnnotationMetadata();
        PersistentEntity targetEntity = entityAssociation.getAssociatedEntity();
        // Schema generation creates the join table in the schema of @JoinTable, or else of the entity that owns it,
        // and quotes it and its columns like that entity's table. Each column of a join condition is quoted like the
        // table it belongs to.
        PersistentEntity joinTableOwner = owningAssociation.getOwner();
        boolean escapeJoinTable = shouldEscape(joinTableOwner);

        List<String> ownerColumns = quoteColumns(shouldEscape(entity),
            resolveJoinTableAssociatedColumns(annotationMetadata, isAssociationOwner, entity, entity.getNamingStrategy()));
        List<String> ownerJoinTableColumns = quoteColumns(escapeJoinTable,
            SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata, isAssociationOwner, entity, joinTableNamingStrategy));
        List<String> targetColumns = quoteColumns(shouldEscape(targetEntity),
            resolveJoinTableAssociatedColumns(annotationMetadata, !isAssociationOwner, targetEntity, targetEntity.getNamingStrategy()));
        List<String> targetJoinTableColumns = quoteColumns(escapeJoinTable,
            SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata, !isAssociationOwner, targetEntity, joinTableNamingStrategy));
        String joinTableName = jsonViewJoinTableName(entityAssociation);
        String joinTableSchema = annotationMetadata
            .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, SqlMembers.SCHEMA)
            .filter(StringUtils::isNotEmpty)
            .orElseGet(() -> SqlQueryBuilderUtils.getSchemaName(joinTableOwner));
        String joinTable = getObjectName(joinTableSchema, joinTableName, escapeJoinTable, true);
        String joinTableQualifier = escapeJoinTable ? quote(joinTableName, true) : joinTableName;

        sb.append("'")
            .append(columnPropertyName)
            .append("': [")
            .append(SELECT_JSON_CLAUSE)
            .append(OPEN_CURLY_BRACKET)
            .append("UNNEST ")
            .append(OPEN_BRACKET)
            .append(SELECT_JSON_CLAUSE)
            .append(OPEN_CURLY_BRACKET);
        createJsonViewQuery(sb, association.getAssociatedEntity(), associatedEntity, false, false);
        sb.append(WHERE_CLAUSE);
        buildJoinColumnMatchPart(sb, associatedEntity.getAliasName(), joinTableQualifier, targetJoinTableColumns, targetColumns);
        sb.append(CLOSE_BRACKET)
            .append(CLOSE_CURLY_BRACKET)
            .append(FROM_CLAUSE)
            .append(joinTable)
            .append(" WITH UPDATE INSERT DELETE")
            .append(WHERE_CLAUSE);
        buildJoinColumnMatchPart(sb, joinTableQualifier, entity.getAliasName(), ownerColumns, ownerJoinTableColumns);
        sb.append("]");
    }

    // The unquoted name of the join table read by a to-many association, see appendJoinTableArray
    private String jsonViewJoinTableName(Association entityAssociation) {
        Association owningAssociation = entityAssociation.getInverseSide().map(Association.class::cast).orElse(entityAssociation);
        return owningAssociation.getAnnotationMetadata()
            .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "name")
            .orElseGet(() -> getMappedName(owningAssociation.getOwner().getNamingStrategy(), owningAssociation));
    }

    /**
     * Builds the mapping of a JSON view: the tree of its tables, each with its JSON key, relationship, allowed operations
     * and JSON fields, as {@link #buildCreateTableStatements(PersistentEntity)} creates the view.
     *
     * @param viewEntity The {@link JsonView} entity
     * @return The mapping or null if the view entity has no entity
     */
    @Nullable SqlJsonViewMapping buildJsonViewMapping(PersistentEntity viewEntity) {
        PersistentEntity entity = getJsonViewEntity(viewEntity).orElse(null);
        if (entity == null) {
            return null;
        }
        return new SqlJsonViewMapping(SqlQueryBuilderUtils.getSchemaName(viewEntity), viewEntity.getPersistedName(),
            jsonViewMappingTable(viewEntity, entity, null, false, true));
    }

    // The table of a view or sub view, as createJsonViewQuery reads it
    private SqlJsonViewMapping.Table jsonViewMappingTable(PersistentEntity viewEntity,
                                                          PersistentEntity entity,
                                                          @Nullable String key,
                                                          boolean nested,
                                                          boolean deleteAllowed) {
        String table = entity.getPersistedName();
        List<SqlJsonViewMapping.Field> fields = new ArrayList<>();
        List<SqlJsonViewMapping.Table> children = new ArrayList<>();
        addJsonViewMappingIdentities(viewEntity, entity, fields);
        for (PersistentProperty property : viewEntity.getPersistentProperties()) {
            // A flex column has no JSON key
            if (property.getDataType() != DataType.OBJECT) {
                addJsonViewMappingProperty(property, entity, List.of(), fields, children);
            }
        }
        Class<? extends Annotation> viewAnnotation = viewEntity.getAnnotationMetadata().hasAnnotation(JsonView.class) ? JsonView.class : JsonSubView.class;
        for (String hiddenPropertyName : viewEntity.getAnnotationMetadata().stringValues(viewAnnotation, "hidden")) {
            PersistentProperty hiddenProperty = entity.getPropertyByName(hiddenPropertyName);
            if (hiddenProperty != null) {
                fields.add(new SqlJsonViewMapping.Field(table, hiddenPropertyName, hiddenProperty.getPersistedName()));
            }
        }
        return new SqlJsonViewMapping.Table(table, key, nested, jsonViewMappingOperations(viewEntity, deleteAllowed), fields, children);
    }

    // The id fields of a view or sub view, as appendJsonViewIdentities reads them
    private void addJsonViewMappingIdentities(PersistentEntity viewEntity, PersistentEntity entity, List<SqlJsonViewMapping.Field> fields) {
        String table = entity.getPersistedName();
        for (PersistentProperty identity : viewEntity.getIdentityProperties()) {
            String identityKey = jsonViewPropertyName(identity);
            if (!identity.getAnnotationMetadata().hasAnnotation(MappedProperty.class)
                && identity.getAnnotationMetadata().hasAnnotation(EmbeddedId.class)) {
                SqlSchemaUtils.jsonViewEmbeddedIdColumns(entity, identity)
                    .forEach((idKey, column) -> fields.add(new SqlJsonViewMapping.Field(table, idKey, column)));
            } else {
                String column = Objects.requireNonNullElse(jsonViewColumnName(identity, identityKey, entity, List.of()), "");
                fields.add(new SqlJsonViewMapping.Field(table, identityKey, column));
            }
        }
    }

    // The operations of a view or sub view table, as appendJsonViewTableAnnotations writes them
    private Set<JsonView.Operation> jsonViewMappingOperations(PersistentEntity viewEntity, boolean deleteAllowed) {
        Set<JsonView.Operation> operations = EnumSet.noneOf(JsonView.Operation.class);
        for (JsonView.Operation operation : getViewSupportedOperations(viewEntity)) {
            if (operation != JsonView.Operation.DELETE || deleteAllowed) {
                operations.add(operation);
            }
        }
        return operations;
    }

    // A property of a view or sub view, as createJsonViewColumnQuery reads it
    private void addJsonViewMappingProperty(PersistentProperty property,
                                            PersistentEntity entity,
                                            List<String> embeddedPath,
                                            List<SqlJsonViewMapping.Field> fields,
                                            List<SqlJsonViewMapping.Table> children) {
        String table = entity.getPersistedName();
        String key = jsonViewPropertyName(property);
        if (property instanceof Association association) {
            addJsonViewMappingAssociation(association, entity, key, embeddedPath, fields, children);
        } else if (property.getAnnotationMetadata().hasAnnotation(JsonViewGenerated.class)) {
            // A generated field is not stored in a column
            fields.add(new SqlJsonViewMapping.Field(table, key, null));
        } else if (property.getDataType() != DataType.OBJECT) {
            String column = jsonViewColumnName(property, key, entity, embeddedPath);
            if (column != null) {
                fields.add(new SqlJsonViewMapping.Field(table, key, column));
            }
        }
    }

    // An association of a view or sub view, as processAssociation reads it
    private void addJsonViewMappingAssociation(Association association,
                                               PersistentEntity entity,
                                               String key,
                                               List<String> embeddedPath,
                                               List<SqlJsonViewMapping.Field> fields,
                                               List<SqlJsonViewMapping.Table> children) {
        if (association.getKind() == Kind.EMBEDDED) {
            // The embedded properties are stored in the same table, with the embedded path in their column names
            List<String> propertiesPath = new ArrayList<>(embeddedPath);
            propertiesPath.add(association.getName());
            for (PersistentProperty embeddedProperty : association.getAssociatedEntity().getPersistentProperties()) {
                addJsonViewMappingProperty(embeddedProperty, entity, propertiesPath, fields, children);
            }
            return;
        }
        PersistentEntity subView = association.getAssociatedEntity();
        PersistentEntity subEntity = getJsonSubViewEntity(subView).orElse(null);
        if (subEntity == null) {
            return;
        }
        if (association.getKind().isSingleEnded()) {
            String subViewKey = association.getAnnotationMetadata().hasAnnotation(JsonUnwrapped.class) ? null : key;
            children.add(jsonViewMappingTable(subView, subEntity, subViewKey, false, true));
            return;
        }
        Association entityAssociation = createAssociationPath(entity, association).getAssociation();
        if (readsJoinTable(entityAssociation) && entityAssociation.getAssociatedEntity().getName().equals(subEntity.getName())) {
            // The join table is the array, each of its rows holds the unnested associated row, which can't be deleted
            children.add(new SqlJsonViewMapping.Table(jsonViewJoinTableName(entityAssociation), key, true,
                EnumSet.of(JsonView.Operation.UPDATE, JsonView.Operation.INSERT, JsonView.Operation.DELETE), List.of(),
                List.of(jsonViewMappingTable(subView, subEntity, null, false, false))));
        } else {
            children.add(jsonViewMappingTable(subView, subEntity, key, true, true));
        }
    }

    private static String jsonViewPropertyName(PersistentProperty property) {
        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        return annotationMetadata.stringValue(SERDE_CONFIG_ANNOTATION, "property")
            .orElse(annotationMetadata.stringValue(JSON_PROPERTY_ANNOTATION).orElse(property.getName()));
    }

    private List<String> quoteColumns(boolean escape, List<String> columns) {
        return escape ? columns.stream().map(this::quote).toList() : columns;
    }

    private void addTable(SqlTableMapping table, Map<String, SqlTableMapping> sqlTableMappingByTableName) {
        boolean addTable = true;
        // tables of the same name in two schemas are two tables
        String key = StringUtils.isEmpty(table.schema()) ? table.name() : table.schema() + "." + table.name();
        if (sqlTableMappingByTableName.containsKey(key)) {
            SqlTableMapping existingSqlTableMapping = sqlTableMappingByTableName.get(key);
            if (table.type() == existingSqlTableMapping.type()) {
                if (LOG.isWarnEnabled() && table.type() == SqlTableMapping.TableType.MAIN) {
                    LOG.warn("Table with name {} has more than one mapped entity. Will use table {}", table.name(), existingSqlTableMapping);
                }
                addTable = false;
            } else if (existingSqlTableMapping.type() == SqlTableMapping.TableType.JOIN) {
                // Remove ad-hoc join table created from one of the entities relation mappings and not an actual entity
                sqlTableMappingByTableName.remove(key);
            } else if (table.type() == SqlTableMapping.TableType.JOIN) {
                // Skip this table mapping ad-hoc join table created from one of the entities relation mappings and not an actual entity
                addTable = false;
            }
        }
        if (addTable) {
            sqlTableMappingByTableName.put(key, table);
        }
    }

    private void addTableCreateStatements(List<String> createStatements, SqlTableMapping table, @Nullable String schema, boolean escape) {
        List<String> primaryColumnsName = new ArrayList<>();
        boolean generatePkAfterColumns = false;
        List<String> columns = new ArrayList<>();

        List<SqlColumnMapping> identities = table.primaryKeyColumns();
        if (CollectionUtils.isNotEmpty(identities)) {
            int idFieldCount = identities.size();
            generatePkAfterColumns = idFieldCount > 1;
            if (!generatePkAfterColumns && idFieldCount > 0 && !identities.getFirst().isAutoGenerated()) {
                // Need to define primary key if id not generated (otherwise defined in column definition)
                generatePkAfterColumns = SqlSchemaUtils.isPrimaryKeyDeclared(identities, dialect);
            }

            for (SqlColumnMapping tableIdentity : identities) {

                String column = tableIdentity.getName();
                if (escape) {
                    column = quote(column);
                }
                primaryColumnsName.add(column);
                if (StringUtils.isNotEmpty(tableIdentity.getDefinition())) {
                    column += " " + tableIdentity.getDefinition();
                } else {
                    column += " " + tableIdentity.getSqlType(dialectOptions);
                    column = appendReservableAndCheckConstraints(column, tableIdentity, escape);
                    if (tableIdentity.isRequired()) {
                        column += " NOT NULL";
                    }
                }
                if (tableIdentity.isAutoGenerated()) {
                    column = addGeneratedStatementToColumn(table, tableIdentity, column, !generatePkAfterColumns, escape);
                }
                columns.add(column);
            }
        }

        for (SqlColumnMapping tableColumn : table.columns()) {
            String column = tableColumn.getName();
            if (escape) {
                column = quote(column);
            }
            if (StringUtils.isNotEmpty(tableColumn.getDefinition())) {
                column += " " + tableColumn.getDefinition();
            } else {
                column += " " + tableColumn.getSqlType(dialectOptions);
                column = appendReservableAndCheckConstraints(column, tableColumn, escape);
                if (tableColumn.isRequired()) {
                    column += " NOT NULL";
                }
            }
            if (tableColumn.isAutoGenerated()) {
                column = addGeneratedStatementToColumn(table, tableColumn, column, false, escape);
            }
            columns.add(column);
        }

        if (dialect == Dialect.SQL_SERVER) {
            createSequenceStatements(table, escape, createStatements);
        }

        String tableName = getObjectName(schema, table.name(), escape, true);
        SqlTableDistribution distribution = dialect == Dialect.ORACLE ? table.distribution() : null;
        StringBuilder builder = new StringBuilder(createTableKeywords(distribution)).append(ifNotExists()).append(tableName).append(" (");
        builder.append(String.join(",", columns));
        if (generatePkAfterColumns) {
            builder.append(", PRIMARY KEY(").append(String.join(",", primaryColumnsName)).append(')');
        }
        if (dialect == Dialect.ORACLE) {
            builder.append(")");
            if (distribution != null) {
                appendDistributionClauses(builder, distribution, escape);
            }
        } else {
            builder.append(");");
        }
        addToCollectionIfNotContains(createStatements, builder.toString());
        if (dialect != Dialect.SQL_SERVER) {
            createSequenceStatements(table, escape, createStatements);
        }
        createAuxiliaryStatements(table, createStatements);
        createIndexStatements(table, tableName, escape, createStatements);
    }

    /**
     * Whether the entity is a {@link Searchable} entity stored as one JSON column on Oracle, the one case the
     * JSON table and its search index are generated for; every other entity keeps the relational DDL.
     */
    private boolean isSearchableJsonEntity(PersistentEntity entity) {
        return dialect == Dialect.ORACLE
            && entity.getAnnotationMetadata().hasAnnotation(Searchable.class)
            && DataAnnotationUtils.hasJsonEntityRepresentationAnnotation(entity.getAnnotationMetadata());
    }

    /**
     * Adds the table of an entity stored as one JSON column ({@code @EntityRepresentation(columnType = JSON)}),
     * a unique index over the identity in the document, and the JSON search index when the entity is {@link Searchable}.
     */
    private void addJsonEntityCreateStatements(List<String> createStatements, List<String> searchIndexStatements, PersistentEntity entity) {
        if (!dialect.supportsJsonEntity()) {
            LOG.error("JSON entity representation is not supported for dialect " + dialect);
            return;
        }
        boolean escape = shouldEscape(entity);
        String tableName = getTableName(entity);
        String jsonColumn = Objects.requireNonNull(getJsonEntityColumn(entity.getAnnotationMetadata()), "JSON entity column");
        String escapedJsonColumn = escape ? quote(jsonEntityColumnName(jsonColumn)) : jsonEntityColumnName(jsonColumn);
        createStatements.add("CREATE TABLE " + ifNotExists() + tableName + " (" + escapedJsonColumn + " JSON NOT NULL);");
        String identityIndex = jsonIdentityIndexStatement(entity, tableName, escapedJsonColumn, escape);
        if (identityIndex != null) {
            createStatements.add(identityIndex);
        }
        TextSearchDialect textSearchDialect = TextSearchDialect.forDialect(dialect);
        if (textSearchDialect == null || !entity.getAnnotationMetadata().hasAnnotation(Searchable.class) || TextSearchSupport.searchFields(entity).isEmpty()) {
            return;
        }
        String indexName = searchIndexName(entity, escape);
        for (String ddl : textSearchDialect.buildJsonSearchIndex(qualifiedIndexName(entity, indexName, escape), tableName, escapedJsonColumn, indexParameters(entity),
            SqlQueryBuilderUtils.getSchemaName(entity))) {
            addToCollectionIfNotContains(searchIndexStatements, ddl);
        }
    }

    /**
     * The JSON column as the queries of a JSON entity name it: they write it unquoted, in the select list, the
     * predicates and the {@code CONTAINS} and {@code JSON_VALUE} calls, so Oracle folds it to upper case, and the
     * table is created with that name. A name a query cannot write unquoted is rejected, as the table would be
     * created but never found.
     */
    private static String jsonEntityColumnName(String jsonColumn) {
        if (!jsonColumn.matches("[A-Za-z][A-Za-z0-9_$#]*")) {
            throw new IllegalArgumentException("The JSON column [" + jsonColumn + "] of a searchable JSON entity must be a plain identifier of letters, digits, _, $ and #,"
                + " as the queries of the entity name it unquoted");
        }
        return jsonColumn.toUpperCase(Locale.ROOT);
    }

    @Override
    public boolean supportsSearchCapability(PersistentEntity entity, SearchCapability capability) {
        TextSearchDialect textSearchDialect = TextSearchDialect.forDialect(dialect);
        return textSearchDialect != null && textSearchDialect.capabilities().contains(capability);
    }

    /**
     * The statements creating the full-text search indexes of a {@link Searchable} entity, for a runtime
     * {@code create} after the schema exists.
     *
     * @param entity The entity
     * @return The statements, empty when the entity is not searchable or the dialect needs no index
     * @since 5.3.0
     */
    @Experimental
    public List<String> buildCreateSearchIndexStatements(PersistentEntity entity) {
        return buildCreateSearchIndexStatements(entity, List.of());
    }

    /**
     * The statements creating the full-text search indexes of a {@link Searchable} entity, with the column
     * definitions of the given providers, such as the type of a vector column.
     *
     * @param entity The entity
     * @param definitionProviders The column definition providers
     * @return The statements, empty when the entity is not searchable or the dialect needs no index
     * @since 5.3.0
     */
    @Experimental
    public List<String> buildCreateSearchIndexStatements(PersistentEntity entity, List<DefinitionProvider> definitionProviders) {
        List<String> statements = new ArrayList<>();
        if (isSearchableJsonEntity(entity)) {
            addJsonEntityCreateStatements(new ArrayList<>(), statements, entity);
            return statements;
        }
        boolean escape = shouldEscape(entity);
        String schema = SqlQueryBuilderUtils.getSchemaName(entity);
        for (SqlTableMapping table : SqlSchemaUtils.getSqlTableMappings(definitionProviders, entity, dialect)) {
            createSearchIndexStatement(entity, table, schema, escape, statements);
        }
        return statements;
    }

    /**
     * The names of the full-text search indexes of a {@link Searchable} entity, escaped as the DDL creates them.
     *
     * @param entity The entity
     * @return The index names, empty when the entity is not searchable or the dialect needs no index
     * @since 5.3.0
     */
    @Experimental
    public List<String> searchIndexNames(PersistentEntity entity) {
        TextSearchDialect textSearchDialect = TextSearchDialect.forDialect(dialect);
        if (textSearchDialect == null || !entity.getAnnotationMetadata().hasAnnotation(Searchable.class) || TextSearchSupport.searchFields(entity).isEmpty()) {
            return List.of();
        }
        boolean escape = shouldEscape(entity);
        if (isSearchableJsonEntity(entity)) {
            return List.of(qualifiedIndexName(entity, searchIndexName(entity, escape), escape));
        }
        return textSearchDialect.searchIndexNames(qualifiedIndexName(entity, searchIndexName(entity, escape), escape), searchColumns(entity, escape));
    }

    /**
     * The schema of the table of an entity, escaped as the DDL renders it, for the lookup and the drop of its
     * full-text search indexes.
     *
     * @param entity The entity
     * @return The escaped schema, or {@code null} when the entity declares none
     * @since 5.3.0
     */
    @Experimental
    @Nullable
    public String searchIndexSchema(PersistentEntity entity) {
        String schema = SqlQueryBuilderUtils.getSchemaName(entity);
        if (StringUtils.isEmpty(schema)) {
            return null;
        }
        return shouldEscape(entity) ? quote(schema, true) : schema;
    }

    /**
     * The escaped name of an index of an entity's table. On Oracle an unqualified index is created in the schema of
     * the session user whatever the table's, so the index of a table in a declared schema is qualified with it:
     * it then lives next to its table, and the same table name in another schema gets its own index rather than
     * failing with ORA-00955. A PostgreSQL index is always created in the schema of its table and cannot be qualified.
     */
    private String qualifiedIndexName(PersistentEntity entity, String indexName, boolean escape) {
        String escaped = escape ? quote(indexName) : indexName;
        String schema = SqlQueryBuilderUtils.getSchemaName(entity);
        if (dialect != Dialect.ORACLE || StringUtils.isEmpty(schema)) {
            return escaped;
        }
        return (escape ? quote(schema, true) : schema) + '.' + escaped;
    }

    @Nullable
    private static String indexParameters(PersistentEntity entity) {
        return entity.getAnnotationMetadata().stringValue(OracleTextIndex.class, OracleTextIndex.MEMBER_PARAMETERS).filter(StringUtils::isNotEmpty).orElse(null);
    }

    private String searchIndexName(PersistentEntity entity, boolean escape) {
        return searchIndexName(entity, getUnescapedTableName(entity), escape);
    }

    /**
     * The name of the search index of an entity: the {@code @Searchable(name)}, checked to be a plain identifier as
     * it is written into the DDL and the Oracle Text calls, else one derived from the table. On PostgreSQL it is
     * kept within 63 bytes with a hash suffix, as the server would truncate a longer name and the index would
     * then never be found under the name {@code exists} and {@code drop} look for.
     */
    private String searchIndexName(PersistentEntity entity, String tableName, boolean escape) {
        String name = entity.getAnnotationMetadata().stringValue(Searchable.class, "name")
            .filter(StringUtils::isNotEmpty)
            .map(TextSearchDialect::requireIndexName)
            .orElseGet(() -> "idx_" + searchIndexTableName(tableName, escape) + SEARCH_INDEX_SUFFIX);
        return normalizeAlias(name);
    }

    private List<TextSearchDialect.SearchColumn> searchColumns(PersistentEntity entity, boolean escape) {
        NamingStrategy namingStrategy = getNamingStrategy(entity);
        List<PersistentProperty> fields = TextSearchSupport.searchFields(entity);
        List<TextSearchDialect.SearchColumn> columns = new ArrayList<>(fields.size());
        for (PersistentProperty field : fields) {
            columns.add(searchColumn(field, getUnescapedTableName(entity), namingStrategy, escape));
        }
        return columns;
    }

    /**
     * The table of a JSON entity has only the JSON column, so the identity is kept unique by an index over its
     * keys in the document, {@code JSON_VALUE(<column>, '$.<key>')}, as the inserts do not name columns. A
     * numeric identity is indexed {@code RETURNING NUMBER}, as a lookup by id compares it as a number and could
     * not use a {@code VARCHAR2} index. An embedded identity is not indexed.
     */
    @Nullable
    private String jsonIdentityIndexStatement(PersistentEntity entity, String tableName, String escapedJsonColumn, boolean escape) {
        StringJoiner keys = new StringJoiner(",");
        for (PersistentProperty identity : entity.getIdentityProperties()) {
            if (!(identity instanceof Association)) {
                String returning = identity.getDataType().isNumeric() ? " RETURNING NUMBER" : "";
                keys.add("JSON_VALUE(" + escapedJsonColumn + ",'" + TextSearchDialect.jsonPath(new PersistentPropertyPath(identity)) + "'" + returning + " ERROR ON ERROR NULL ON EMPTY)");
            }
        }
        if (keys.length() == 0) {
            return null;
        }
        String indexName = "idx_" + prepareNames(getUnescapedTableName(entity)) + "_id";
        return "CREATE UNIQUE INDEX " + ifNotExists() + qualifiedIndexName(entity, indexName, escape) + " ON " + tableName + " (" + keys + ");";
    }

    /**
     * Adds the full-text search index of a {@link Searchable} entity, when the dialect backs search with an index.
     */
    private void createSearchIndexStatement(PersistentEntity entity, SqlTableMapping table, @Nullable String schema, boolean escape, List<String> createStatements) {
        if (table.type() != SqlTableMapping.TableType.MAIN || !entity.getAnnotationMetadata().hasAnnotation(Searchable.class)) {
            return;
        }
        String escapedTableName = getObjectName(schema, table.name(), escape, true);
        TextSearchDialect textSearchDialect = TextSearchDialect.forDialect(dialect);
        if (textSearchDialect == null) {
            return;
        }
        List<PersistentProperty> fields = TextSearchSupport.searchFields(entity);
        if (fields.isEmpty()) {
            return;
        }
        NamingStrategy namingStrategy = getNamingStrategy(entity);
        List<TextSearchDialect.SearchColumn> columns = new ArrayList<>(fields.size());
        for (PersistentProperty field : fields) {
            columns.add(searchColumn(field, table.name(), namingStrategy, escape));
        }
        String language = TextSearchSupport.requireLanguageName(TextSearchSupport.resolveLanguage(entity));
        String indexName = searchIndexName(entity, table.name(), escape);
        String languageColumn = languageColumn(entity, namingStrategy, escape);
        for (String ddl : textSearchDialect.buildSearchIndex(qualifiedIndexName(entity, indexName, escape), escapedTableName, columns, language, languageColumn, indexParameters(entity),
            SqlQueryBuilderUtils.getSchemaName(entity))) {
            addToCollectionIfNotContains(createStatements, ddl);
        }
    }

    /**
     * A searched column, with the trigram index of a fuzzy field.
     */
    private TextSearchDialect.SearchColumn searchColumn(PersistentProperty field, String tableName, NamingStrategy namingStrategy, boolean escape) {
        String column = namingStrategy.mappedName(Collections.emptyList(), field);
        String trigramIndex = null;
        if (TextSearchSupport.isSearchFieldFuzzy(field.getAnnotationMetadata())) {
            // kept within PostgreSQL's 63 bytes with a hash suffix, so long names do not collide after truncation
            String name = normalizeAlias("idx_" + searchIndexTableName(tableName, escape) + "_" + prepareNames(column) + "_trgm");
            trigramIndex = escape ? quote(name) : name;
        }
        return new TextSearchDialect.SearchColumn(
            escape ? quote(column) : column,
            TextSearchSupport.searchFieldWeight(field.getAnnotationMetadata()),
            trigramIndex
        );
    }

    /**
     * The column of the {@code @Language} property that holds each row's text search configuration, if any.
     */
    @Nullable
    private String languageColumn(PersistentEntity entity, NamingStrategy namingStrategy, boolean escape) {
        PersistentProperty languageProperty = TextSearchSupport.languageProperty(entity);
        if (languageProperty == null) {
            return null;
        }
        String column = namingStrategy.mappedName(Collections.emptyList(), languageProperty);
        return escape ? quote(column) : column;
    }

    private static String createTableKeywords(@Nullable SqlTableDistribution distribution) {
        if (distribution == null) {
            return "CREATE TABLE ";
        }
        return switch (distribution.type()) {
            case SHARDED -> "CREATE SHARDED TABLE ";
            case DUPLICATED -> "CREATE DUPLICATED TABLE ";
        };
    }

    private void appendDistributionClauses(StringBuilder builder, SqlTableDistribution distribution, boolean escape) {
        if (distribution.type() == SqlTableDistribution.Type.SHARDED) {
            SqlTableDistribution.ParentTable parent = distribution.parent();
            if (parent != null) {
                builder.append(" PARENT ").append(getObjectName(parent.schema(), parent.name(), parent.escape(), true));
            }
            builder.append(" PARTITION BY CONSISTENT HASH (")
                .append(distribution.keyColumns().stream().map(column -> escape ? quote(column) : column).collect(Collectors.joining(",")))
                .append(") PARTITIONS AUTO");
            if (StringUtils.isNotEmpty(distribution.tablespace())) {
                builder.append(" TABLESPACE SET ").append(distribution.tablespace());
            }
        } else if (StringUtils.isNotEmpty(distribution.tablespace())) {
            builder.append(" TABLESPACE ").append(distribution.tablespace());
        }
    }

    private String appendReservableAndCheckConstraints(String column, SqlColumnMapping tableColumn, boolean escape) {
        StringBuilder result = new StringBuilder(column);
        if (tableColumn.isReservable()) {
            if (dialect != Dialect.ORACLE) {
                throw new IllegalStateException("Reservable columns are only supported for Oracle");
            }
            result.append(" RESERVABLE");
        }
        for (SqlColumnMapping.SqlCheckConstraint checkConstraint : tableColumn.getCheckConstraints()) {
            String columnName = tableColumn.getName();
            if (escape) {
                columnName = quote(columnName);
            }
            String constraintName = checkConstraint.name();
            if (escape) {
                constraintName = quote(constraintName);
            }
            result.append(String.format(CONSTRAINT_CHECK_TEMPLATE, constraintName, columnName, checkConstraint.operator(), checkConstraint.value()));
        }
        return result.toString();
    }

    private void createAuxiliaryStatements(SqlTableMapping table, List<String> createStatements) {
        List<String> auxiliaryStatements = table.auxiliaryStatements();
        if (CollectionUtils.isEmpty(auxiliaryStatements)) {
            return;
        }
        for (String auxiliaryStatement : auxiliaryStatements) {
            addToCollectionIfNotContains(createStatements, dialect == Dialect.ORACLE ? auxiliaryStatement : auxiliaryStatement + ';');
        }
    }

    private void createSequenceStatements(SqlTableMapping table, boolean escape, List<String> createStatements) {
        List<SqlSequenceMapping> sequences = table.sequences();
        if (CollectionUtils.isEmpty(sequences)) {
            return;
        }
        for (SqlSequenceMapping sequence : sequences) {
            if (sequence.definition() != null) {
                addToCollectionIfNotContains(createStatements, sequence.definition());
            } else {
                GeneratedValue.Type idGeneratorType = SqlSchemaUtils.resolveGeneratedValueType(sequence, dialect);
                boolean isSequence = idGeneratorType == SEQUENCE;
                if (isSequence) {
                    addToCollectionIfNotContains(createStatements, createSequenceStmt(table, sequence, escape));
                }
            }
        }
    }

    private void createIndexStatements(SqlTableMapping table, String escapedTableName, boolean escape, List<String> createStatements) {
        List<SqlIndexMapping> indexes = table.indexes();
        if (CollectionUtils.isEmpty(indexes)) {
            return;
        }
        List<String> indexNames = new ArrayList<>(indexes.size());
        for (SqlIndexMapping indexMapping : indexes) {
            String indexName = createIndexName(table, indexMapping, escape);
            if (indexNames.contains(indexName)) {
                continue;
            }
            indexNames.add(indexName);
            addToCollectionIfNotContains(createStatements, createIndexStatement(table, indexMapping, indexName, escapedTableName, escape));
        }
    }

    private String createIndexName(SqlTableMapping tableMapping, SqlIndexMapping indexMapping, boolean escape) {
        // Create index name without escaped table name and then escape if needed
        String indexName = SqlSchemaUtils.resolveIndexName(tableMapping.name(), indexMapping);
        if (escape) {
            indexName = quote(indexName);
        }
        return indexName;
    }

    @SuppressWarnings("java:S3776")
    private String createIndexStatement(SqlTableMapping tableMapping, SqlIndexMapping indexMapping, String indexName, String escapedTableName, boolean escape) {
        String columnNames = String.join(", ", indexMapping.columns());
        SqlIndexDefinitionProvider sqlIndexDefinitionProvider = indexMapping.sqlIndexDefinitionProvider();
        if (sqlIndexDefinitionProvider != null) {
            return sqlIndexDefinitionProvider.getIndexDefinition(
                indexName,
                escapedTableName,
                indexMapping.columns(),
                escape,
                this::quote,
                indexMapping,
                dialect,
                supportsIfExists()
            );
        }

        StringBuilder indexBuilder = new StringBuilder();
        indexBuilder.append("CREATE ");
        if (indexMapping.unique()) {
            indexBuilder.append("UNIQUE ");
        } else if (indexMapping.spatial() && (dialect == Dialect.MYSQL || dialect == Dialect.SQL_SERVER || dialect == Dialect.H2)) {
            indexBuilder.append("SPATIAL ");
        }
        indexBuilder.append("INDEX ").append(ifNotExists());
        String indexColumnNames = escape ? String.join(", ", Arrays.stream(indexMapping.columns()).map(this::quote).toList()) : columnNames;
        indexBuilder.append(indexName).append(" ON ").append(escapedTableName);
        if (indexMapping.spatial() && dialect == Dialect.POSTGRES) {
            indexBuilder.append(" USING GIST");
        }
        indexBuilder.append(" (").append(indexColumnNames);
        if (dialect == Dialect.ORACLE) {
            indexBuilder.append(")");
            if (indexMapping.spatial()) {
                indexBuilder.append(" INDEXTYPE IS MDSYS.SPATIAL_INDEX");
            }
            SqlTableDistribution distribution = tableMapping.distribution();
            if (distribution != null && distribution.type() == SqlTableDistribution.Type.SHARDED) {
                // Oracle rejects global indexes on sharded tables
                indexBuilder.append(" LOCAL");
            }
        } else if (dialect == Dialect.SQL_SERVER) {
            indexBuilder.append(")");
            if (indexMapping.spatial()) {
                // sqlserver geospatial columns can be geometry or geography type
                // when geometry column type is used, the index must have BOUNDING_BOX
                Optional<SqlColumnMapping> optSqlColumnMapping = tableMapping.columns()
                    .stream()
                    .filter(column -> column.getName().equals(indexMapping.columns()[0]))
                    .findFirst();
                if (optSqlColumnMapping.isPresent()) {
                    String definition = optSqlColumnMapping.get().getDefinition();
                    if (definition != null && definition.toLowerCase().contains("geometry")) {
                        Integer srid = indexMapping.srid();
                        if (Objects.equals(Srid.WGS_84, srid) || Objects.equals(Srid.ETRS_89, srid)) {
                            indexBuilder.append(" USING GEOMETRY_GRID WITH (BOUNDING_BOX = (-180, -90, 180,  90))");
                        } else if (Objects.equals(Srid.WEB_MERCATOR, srid)) {
                            indexBuilder.append(" USING GEOMETRY_GRID WITH (BOUNDING_BOX = (-20037508.3427892, -20037508.3427892, 20037508.3427892,  20037508.3427892))");
                        }
                    }
                }
            }
            indexBuilder.append(";");
        } else {
            indexBuilder.append(");");
        }
        return indexBuilder.toString();
    }

    private static String shardedSequenceClauses(SqlSequenceMapping sequence) {
        // A sharded sequence can use every digit of MAXVALUE, and the default of 28 digits doesn't fit the column of a Java number
        return switch (sequence.dataType()) {
            case LONG -> " MAXVALUE 999999999999999999 SHARD";
            case INTEGER -> " MAXVALUE 999999999 SHARD";
            default -> " SHARD";
        };
    }

    private String createSequenceStmt(SqlTableMapping table, SqlSequenceMapping sequence, boolean escape) {
        String sequenceName;
        if (dialect == Dialect.POSTGRES) {
            // Created with the same name as the inserts refer to it in nextval('...')
            sequenceName = SqlSchemaUtils.postgresSequenceReference(table.schema(), SqlSchemaUtils.sequenceName(table, sequence), escape);
        } else {
            sequenceName = getObjectName(table.schema(), resolveSequenceName(table, sequence), escape, true);
        }
        final boolean isSqlServer = dialect == Dialect.SQL_SERVER;
        String createSequenceStmt = "CREATE SEQUENCE " + ifNotExists() + sequenceName;
        if (isSqlServer) {
            createSequenceStmt += " AS BIGINT";
        }

        createSequenceStmt += " MINVALUE 1 START WITH 1";
        if (dialect == Dialect.ORACLE) {
            createSequenceStmt += " CACHE 100 NOCYCLE";
            SqlTableDistribution distribution = table.distribution();
            if (distribution != null && distribution.type() == SqlTableDistribution.Type.SHARDED) {
                createSequenceStmt += shardedSequenceClauses(sequence);
            }
        } else {
            if (isSqlServer) {
                createSequenceStmt += " INCREMENT BY 1";
            }
        }
        return createSequenceStmt;
    }

    /**
     * Oracle 23ai accepts {@code IF NOT EXISTS} in {@code CREATE} statements, so generating a schema that already
     * exists does not fail.
     *
     * @return The clause, followed by a space, or an empty string
     */
    private String ifNotExists() {
        return supportsIfExists() ? "IF NOT EXISTS " : "";
    }

    /**
     * Oracle 23ai accepts {@code IF EXISTS} in {@code DROP} statements.
     *
     * @return The clause, followed by a space, or an empty string
     */
    private String ifExists() {
        return supportsIfExists() ? "IF EXISTS " : "";
    }

    private boolean supportsIfExists() {
        return dialect == Dialect.ORACLE && dialectOptions.isVersionAtLeast(SqlDialectOptions.ORACLE_23_1_0_VERSION);
    }

    /**
     * {@code SYS_GUID()} returns 16 bytes, which a {@code VARCHAR} column stores as 32 hex digits that are not a UUID
     * string. From 23.9, {@code UUID()} generates a version 4 UUID, and {@code RAW_TO_UUID} formats it with dashes.
     * A custom column definition, such as {@code RAW(16)}, keeps {@code SYS_GUID()}: Oracle cannot store the
     * formatted string in a binary column (ORA-01465).
     *
     * @param columnMapping The column
     * @return The default value expression
     */
    private String oracleUuidDefault(SqlColumnMapping columnMapping) {
        if (StringUtils.isEmpty(columnMapping.getDefinition())
            && dialectOptions.isVersionAtLeast(SqlDialectOptions.ORACLE_23_9_0_VERSION)) {
            return "RAW_TO_UUID(UUID())";
        }
        return "SYS_GUID()";
    }

    /**
     * The table part of a derived search index name. A quoted table keeps its case, as {@code "Book"} and
     * {@code "book"} are two tables of one schema whose indexes must not share a name.
     */
    private String searchIndexTableName(String tableName, boolean escape) {
        String name = prepareNames(tableName);
        if (!escape) {
            return name;
        }
        String cased = tableName.replace(" ", "").replace("\"", "");
        return cased.equals(name) ? name : cased;
    }

    private String prepareNames(String columnList) {
        return columnList.chars()
            .mapToObj(c -> String.valueOf((char) c))
            .filter(x -> !x.equals(" "))
            .filter(x -> !x.equals("\""))
            .map(String::toLowerCase)
            .collect(Collectors.joining());
    }

    @Override
    protected String getTableAsKeyword() {
        return BLANK_SPACE;
    }

    @SuppressWarnings("java:S3776")
    private String addGeneratedStatementToColumn(SqlTableMapping table, SqlColumnMapping columnMapping, String column, boolean isPk, boolean escape) {
        GeneratedValue.Type type = columnMapping.getGeneratedValueType();
        DataType dataType = columnMapping.getDataType();
        if (type == AUTO) {
            if (dataType == DataType.UUID) {
                type = UUID;
            } else if (dialect == Dialect.ORACLE) {
                type = SEQUENCE;
            } else {
                type = IDENTITY;
            }
        }
        boolean addPkBefore = dialect != Dialect.H2 && dialect != Dialect.ORACLE;
        if (isPk && addPkBefore) {
            column += " PRIMARY KEY";
        }
        switch (dialect) {
            case POSTGRES:
                if (type == SEQUENCE) {
                    column += " NOT NULL";
                } else if (type == IDENTITY) {
                    if (isPk) {
                        column += " GENERATED ALWAYS AS IDENTITY";
                    } else {
                        column += " NOT NULL";
                    }
                } else if (type == UUID) {
                    column += " NOT NULL DEFAULT uuid_generate_v4()";
                }
                break;
            case H2:
                if (type == SEQUENCE) {
                    column += " NOT NULL";
                } else if (type == IDENTITY) {
                    if (isPk) {
                        column += " GENERATED ALWAYS AS IDENTITY";
                    } else {
                        column += " NOT NULL";
                    }
                } else if (type == UUID) {
                    column += " NOT NULL DEFAULT random_uuid()";
                }
                break;
            case SQL_SERVER:
                if (type == UUID) {
                    column += " NOT NULL DEFAULT newid()";
                } else if (type == SEQUENCE) {
                    if (isPk) {
                        column += " NOT NULL";
                    }
                    column += " DEFAULT NEXT VALUE FOR " + getDefaultSequenceName(table, columnMapping, escape);
                } else {
                    column += " IDENTITY(1,1) NOT NULL";
                }
                break;
            case ORACLE:
                // for Oracle, we use sequences so just add NOT NULL
                // then alter the table for sequences
                if (type == UUID) {
                    column += " DEFAULT " + oracleUuidDefault(columnMapping) + " NOT NULL";
                } else if (type == IDENTITY) {
                    if (isPk) {
                        column += " GENERATED BY DEFAULT ON NULL AS IDENTITY (MINVALUE 1 START WITH 1 CACHE 100 NOCYCLE)";
                    } else {
                        column += " NOT NULL";
                    }
                } else {
                    column += " NOT NULL";
                }
                break;
            case MYSQL:
                if (type == UUID) {
                    column += " NOT NULL";
                } else if (dataType.isNumeric()) {
                    column += " AUTO_INCREMENT";
                }
                break;
            case SQLITE:
                if (type == UUID) {
                    column += " NOT NULL DEFAULT (lower(hex(randomblob(4))||'-'||hex(randomblob(2))||'-'||'4'||substr(hex(randomblob(2)),2)||'-'||substr('89ab',abs(random())%4+1,1)||substr(hex(randomblob(2)),2)||'-'||hex(randomblob(6))))";
                }
                break;
            default:
                if (type == UUID) {
                    column += " NOT NULL DEFAULT random_uuid()";
                }
        }
        if (isPk && !addPkBefore) {
            column += " PRIMARY KEY";
        }
        return column;
    }

    private String getDefaultSequenceName(SqlTableMapping table, SqlColumnMapping column, boolean escape) {
        SqlSequenceMapping sequence = table.sequences().stream()
            .filter(candidate -> candidate.columnName().equals(column.getName()))
            .findFirst()
            .orElseThrow(() -> new MappingException("No sequence mapping found for generated column: " + column.getName()));
        return getObjectName(table.schema(), resolveSequenceName(table, sequence), escape, true);
    }

    private String resolveSequenceName(SqlTableMapping table, SqlSequenceMapping sequence) {
        return SqlSchemaUtils.resolveSequenceName(table, sequence, dialect);
    }

    private List<String> resolveJoinTableAssociatedColumns(AnnotationMetadata annotationMetadata, boolean associationOwner, PersistentEntity entity, NamingStrategy namingStrategy) {
        List<String> joinColumns = SqlQueryBuilderUtils.getJoinedColumns(annotationMetadata, associationOwner, REFERENCED_COLUMN_NAME);
        if (!joinColumns.isEmpty()) {
            return joinColumns;
        }
        if (!entity.hasIdentity()) {
            throw new MappingException("Cannot have a foreign key association without an ID on entity: " + entity.getName());
        }
        PersistentProperty identity = entity.getIdentity();
        List<String> columns = new ArrayList<>();
        PersistentEntityUtils.traversePersistentProperties(identity, (associations, property) -> {
            String columnName = getMappedName(namingStrategy, associations, property);
            columns.add(columnName);
        });
        return columns;
    }

    @Override
    protected SqlSelectionVisitor createSelectionVisitor(AnnotationMetadata annotationMetadata, QueryState queryState, boolean distinct) {
        return new SqlSelectionVisitor(queryState, annotationMetadata, distinct);
    }

    @Override
    protected ReturningSelectionVisitor createReturningSelectionVisitor(AnnotationMetadata annotationMetadata, QueryState queryState, boolean distinct) {
        return new DefaultReturningSelectionVisitor(queryState, annotationMetadata, distinct);
    }

    @Override
    public String resolveJoinType(Join.Type jt) {
        if (!this.dialect.supportsJoinType(jt)) {
            throw new IllegalArgumentException("Unsupported join type [" + jt + "] by dialect [" + this.dialect + "]");
        }
        return switch (jt) {
            case LEFT, LEFT_FETCH -> " LEFT JOIN ";
            case RIGHT, RIGHT_FETCH -> " RIGHT JOIN ";
            case OUTER, OUTER_FETCH -> " FULL OUTER JOIN ";
            default -> " INNER JOIN ";
        };
    }

    @Override
    public QueryResult buildInsert(AnnotationMetadata repositoryMetadata, InsertQueryDefinition definition) {
        if (definition.returning() && !getDialect().supportsInsertReturning()) {
            throw new IllegalStateException("Dialect: " + getDialect() + " doesn't support INSERT ... RETURNING clause");
        }
        PersistentEntity entity = definition.persistentEntity();

        boolean escape = shouldEscape(entity);
        final String unescapedTableName = getUnescapedTableName(entity);
        final String unescapedSchema = SqlQueryBuilderUtils.getSchemaName(entity);

        String builder;
        List<String> resultColumns = new ArrayList<>();
        List<String> unescapedColumns = new ArrayList<>();
        List<DataType> resultColumnTypes = new ArrayList<>();
        List<QueryParameterBinding> parameterBindings = new ArrayList<>();

        if (isJsonEntity(repositoryMetadata, entity)) {
            AnnotationValue<EntityRepresentation> entityRepresentationAnnotationValue = entity.getAnnotationMetadata().getAnnotation(EntityRepresentation.class);
            if (entityRepresentationAnnotationValue == null) {
                throw new MappingException("Cannot find entity representation annotation for entity: " + entity.getName());
            }
            String columnName = entityRepresentationAnnotationValue.getRequiredValue("column", String.class);
            int key = 1;
            builder = INSERT_INTO + getTableName(entity) + " VALUES (" + formatParameter(key) + ")";
            for (PersistentProperty identity : entity.getIdentityProperties()) {
                if (identity.isGenerated()) {
                    String identityName = identity.getAnnotationMetadata().stringValue(SERDE_CONFIG_ANNOTATION, "property")
                        .orElse(identity.getAnnotationMetadata().stringValue(JSON_PROPERTY_ANNOTATION)
                            .orElse(identity.getName()));
                    resultColumns.add(identityName);
                    resultColumnTypes.add(identity.getDataType());
                    unescapedColumns.add(identityName);
                    builder = "BEGIN " + builder + " RETURNING JSON_VALUE(" + columnName + ",'$." + identityName + "') INTO " + formatParameter(key + 1) + "; END;";
                }
                parameterBindings.add(new QueryParameterBinding() {

                    @Override
                    public String getName() {
                        return String.valueOf(key);
                    }

                    @Override
                    public String getKey() {
                        return String.valueOf(key);
                    }

                    @Override
                    public DataType getDataType() {
                        return DataType.JSON;
                    }

                    @Override
                    public JsonDataType getJsonDataType() {
                        return JsonDataType.DEFAULT;
                    }

                });
            }
        } else {

            NamingStrategy namingStrategy = getNamingStrategy(entity);
            Set<String> identityColumns = SqlQueryBuilderUtils.getIdentityColumns(entity, namingStrategy);

            Collection<? extends PersistentProperty> persistentProperties = entity.getPersistentProperties();
            List<String> columns = new ArrayList<>();
            List<String> values = new ArrayList<>();

            for (PersistentProperty prop : persistentProperties) {
                PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), prop, (associations, property) -> {
                    if (SqlQueryBuilderUtils.isSharedIdentityColumn(identityColumns, associations, getMappedName(namingStrategy, associations, property))) {
                        // The column is written by the identity
                        return;
                    }
                    boolean generated = SqlQueryBuilderUtils.isGeneratedProperty(property, associations);
                    if (generated) {
                        String columnName = getMappedName(namingStrategy, associations, property);
                        unescapedColumns.add(columnName);
                        if (escape) {
                            columnName = quote(columnName);
                        }
                        resultColumns.add(columnName);
                        resultColumnTypes.add(property.getDataType());
                        return;
                    }

                    addWriteExpression(values, property);

                    String key = String.valueOf(values.size());
                    String[] path = asStringPath(associations, property);
                    parameterBindings.add(createParameterBinding(key, property, path));

                    String columnName = getMappedName(namingStrategy, associations, property);
                    unescapedColumns.add(columnName);
                    if (escape) {
                        columnName = quote(columnName);
                    }
                    columns.add(columnName);
                    resultColumns.add(columnName);
                    resultColumnTypes.add(property.getDataType());
                });
            }
            if (entity.hasVersion()) {
                PersistentProperty version = entity.getVersion();
                if (!version.isGenerated()) {
                    addWriteExpression(values, version);

                    String key = String.valueOf(values.size());
                    parameterBindings.add(new QueryParameterBinding() {

                        @Override
                        public String getName() {
                            return key;
                        }

                        @Override
                        public String getKey() {
                            return key;
                        }

                        @Override
                        public DataType getDataType() {
                            return version.getDataType();
                        }

                        @Override
                        public String[] getPropertyPath() {
                            return new String[]{version.getName()};
                        }
                    });

                    String columnName = getMappedName(namingStrategy, Collections.emptyList(), version);
                    unescapedColumns.add(columnName);
                    if (escape) {
                        columnName = quote(columnName);
                    }
                    columns.add(columnName);
                    resultColumns.add(columnName);
                    resultColumnTypes.add(version.getDataType());
                }
            }

            for (PersistentProperty identity : entity.getIdentityProperties()) {
                // Property skipped
                PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), identity, (associations, property) -> {
                    String unescapedColumnName = getMappedName(namingStrategy, associations, property);
                    String columnName = unescapedColumnName;
                    if (escape) {
                        columnName = quote(columnName);
                    }

                    boolean isSequence = false;
                    if (SqlQueryBuilderUtils.isNotForeign(associations)) {

                        unescapedColumns.add(unescapedColumnName);
                        resultColumns.add(columnName);
                        resultColumnTypes.add(property.getDataType());

                        Optional<AnnotationValue<GeneratedValue>> generated = property.findAnnotation(GeneratedValue.class);
                        if (generated.isPresent()) {
                            GeneratedValue.Type idGeneratorType = generated
                                .flatMap(av -> av.enumValue(GeneratedValue.Type.class))
                                .orElseGet(() -> selectAutoStrategy(property));
                            if (idGeneratorType == SEQUENCE) {
                                isSequence = true;
                            } else if (dialect != Dialect.MYSQL || property.getDataType() != DataType.UUID) {
                                // Property skipped
                                return;
                            }
                        }
                    }

                    if (isSequence) {
                        values.add(getSequenceStatement(unescapedSchema, unescapedTableName, property, escape));
                    } else {
                        addWriteExpression(values, property);

                        String key = String.valueOf(values.size());
                        String[] path = asStringPath(associations, property);
                        parameterBindings.add(createParameterBinding(key, property, path));
                    }

                    columns.add(columnName);
                });
            }

            if (columns.isEmpty()) {
                // MySQL/MariaDB do not support DEFAULT VALUES syntax
                if (dialect == Dialect.MYSQL) {
                    builder = INSERT_INTO + getTableName(entity) + " () VALUES ()";
                } else if (dialect == Dialect.ORACLE) {
                    builder = INSERT_INTO + getTableName(entity) + " VALUES (DEFAULT)";
                } else {
                    builder = INSERT_INTO + getTableName(entity) + " DEFAULT VALUES";
                }
            } else {
                builder = INSERT_INTO + getTableName(entity) +
                    " (" + String.join(",", columns) + CLOSE_BRACKET + " " +
                    "VALUES (" + String.join(String.valueOf(COMMA), values) + CLOSE_BRACKET;
            }

            if (definition.returning()) {
                if (dialect == Dialect.ORACLE) {
                    // For Oracle use RETURNING all result columns INTO placeholders with CallableStatement.
                    if (resultColumns.isEmpty()) {
                        throw new IllegalStateException("INSERT ... RETURNING requires at least one column to return for entity: " + entity.getName());
                    }
                    List<String> outPlaceholders = new ArrayList<>(resultColumns.size());
                    for (int i = 0; i < resultColumns.size(); i++) {
                        outPlaceholders.add(formatParameter(values.size() + 1 + i).name());
                    }
                    builder = "BEGIN " + builder + " RETURNING " + String.join(",", resultColumns) + " INTO " + String.join(",", outPlaceholders) + "; END;";
                } else {
                    // Postgres and others using a result set for RETURNING
                    builder += RETURNING + String.join(",", resultColumns);
                }
            }
        }
        if (definition.returning() && dialect == Dialect.ORACLE) {
            // Attach OUT parameter bindings metadata (columns listed in RETURNING ...)
            List<QueryOutParameterBinding> outBindings = new ArrayList<>();
            for (int i = 0; i < unescapedColumns.size(); i++) {
                final String col = unescapedColumns.get(i);
                final DataType dt = i < resultColumnTypes.size() ? resultColumnTypes.get(i) : DataType.STRING;
                outBindings.add(new QueryOutParameterBinding() {
                    @Override
                    public String getName() {
                        return col;
                    }

                    @Override
                    public DataType getDataType() {
                        return dt;
                    }
                });
            }
            return QueryResult.of(builder, List.of(), parameterBindings, outBindings, Map.of());
        }
        return QueryResult.of(builder,
            Collections.emptyList(),
            parameterBindings,
            Collections.emptyMap());
    }

    @Override
    public QueryResult buildUpsert(AnnotationMetadata repositoryMetadata, UpsertQueryDefinition definition) {
        return new SqlUpsertQueryBuilder(this).build(repositoryMetadata, definition);
    }

    final QueryParameterBinding createParameterBinding(String key, PersistentProperty property, String[] path) {
        return new QueryParameterBinding() {
            @Override
            public String getName() {
                return key;
            }

            @Override
            public String getKey() {
                return key;
            }

            @Override
            public DataType getDataType() {
                return property.getDataType();
            }

            @Override
            public JsonDataType getJsonDataType() {
                return property.getJsonDataType();
            }

            @Override
            public String[] getPropertyPath() {
                return path;
            }
        };
    }

    final String[] asStringPath(List<Association> associations, PersistentProperty property) {
        if (associations.isEmpty()) {
            return new String[]{property.getName()};
        }
        return Stream.concat(associations.stream().map(Association::getName), Stream.of(property.getName()))
            .toArray(String[]::new);
    }

    final String getSequenceStatement(String unescapedSchemaName, String unescapedTableName, PersistentProperty identity, boolean escape) {
        final String sequenceName = resolveSequenceName(identity, unescapedTableName);
        return switch (dialect) {
            case ORACLE -> (StringUtils.isEmpty(unescapedSchemaName) ? "" : quote(unescapedSchemaName, true) + DOT) + quote(sequenceName, true) + ".nextval";
            case POSTGRES -> "nextval('" + SqlSchemaUtils.postgresSequenceReferenceLiteral(unescapedSchemaName,
                SqlSequenceName.of(identity.getAnnotationMetadata().stringValue(GeneratedValue.class, "ref").orElse(null), unescapedTableName),
                escape) + "')";
            case SQL_SERVER -> "NEXT VALUE FOR " + (StringUtils.isEmpty(unescapedSchemaName) ? "" : quote(unescapedSchemaName, true) + DOT) + quote(sequenceName, true);
            default -> throw new IllegalStateException("Cannot generate a sequence for dialect: " + dialect);
        };
    }

    private String resolveSequenceName(PersistentProperty identity, String unescapedTableName) {
        return identity.getAnnotationMetadata().stringValue(GeneratedValue.class, "ref")
            .map(n -> {
                if (StringUtils.isEmpty(n)) {
                    return unescapedTableName + SqlQueryBuilderUtils.SEQ_SUFFIX;
                } else {
                    return n;
                }
            })
            .orElseGet(() -> unescapedTableName + SqlQueryBuilderUtils.SEQ_SUFFIX);
    }

    @Override
    protected String getRawAliasName(PersistentEntity entity) {
        return entity.getAliasName();
    }

    @Override
    public String getTableName(PersistentEntity entity) {
        boolean escape = shouldEscape(entity);
        String tableName = entity.getPersistedName();
        String schema = SqlQueryBuilderUtils.getSchemaName(entity);
        return getObjectName(schema, tableName, escape, true);
    }

    private String getObjectName(@Nullable String schema, String objectName, boolean escape, boolean objectSupportsDynamicValues) {
        if (StringUtils.isNotEmpty(schema)) {
            Objects.requireNonNull(schema);
            if (escape) {
                return quote(schema, true) + '.' + quote(objectName, objectSupportsDynamicValues);
            } else {
                return schema + '.' + objectName;
            }
        } else {
            return escape ? quote(objectName, objectSupportsDynamicValues) : objectName;
        }
    }

    final boolean addWriteExpression(List<String> values, PersistentProperty property) {
        DataType dt = property.getDataType();
        String transformer = getDataTransformerWriteValue(null, property).orElse(null);
        if (transformer != null) {
            return values.add(transformer);
        }
        String param = formatParameter(values.size() + 1).name();
        if (dt == DataType.JSON) {
            switch (dialect) {
                case POSTGRES -> values.add("to_json(" + param + "::json)");
                case H2 -> values.add(param + " FORMAT JSON");
                case MYSQL -> values.add("CONVERT(" + param + " USING UTF8MB4)");
                default -> values.add(param);
            }
            return true;
        }
        if (isJsonOrWktGeometry(property)) {
            switch (dialect) {
                case ORACLE -> values.add(getOracleGeometryExpression(param, property));
                case MYSQL -> values.add(getMysqlGeometryExpression(param, property));
                case SQL_SERVER -> values.add(getSqlServerGeometryExpression(param, property));
                case POSTGRES, H2 -> values.add(getPostgresGeometryExpression(param, property));
                default -> values.add(param);
            }
            return true;
        }
        return values.add(param);
    }

    @Override
    protected void appendUpdateSetParameter(StringBuilder sb, @Nullable String alias, PersistentProperty prop, Runnable appendParameter) {
        String transformed = getDataTransformerWriteValue(alias, prop).orElse(null);
        if (transformed != null) {
            appendTransformed(sb, transformed, appendParameter);
            return;
        }
        if (prop.getDataType() == DataType.JSON) {
            switch (dialect) {
                case H2:
                    appendParameter.run();
                    sb.append(" FORMAT JSON");
                    break;
                case MYSQL:
                    sb.append("CONVERT(");
                    appendParameter.run();
                    sb.append(" USING UTF8MB4)");
                    break;
                case POSTGRES:
                    sb.append("to_json(");
                    appendParameter.run();
                    sb.append("::json)");
                    break;
                default:
                    super.appendUpdateSetParameter(sb, alias, prop, appendParameter);
            }
        } else if (isJsonOrWktGeometry(prop)) {
            switch (dialect) {
                case ORACLE:
                    appendOracleGeometryExpression(sb, prop, appendParameter);
                    break;
                case MYSQL:
                    appendMysqlGeometryExpression(sb, prop, appendParameter);
                    break;
                case SQL_SERVER:
                    appendSqlServerGeometryExpression(sb, prop, appendParameter);
                    break;
                case POSTGRES, H2:
                    appendPostgresGeometryExpression(sb, prop, appendParameter);
                    break;
                default:
                    super.appendUpdateSetParameter(sb, alias, prop, appendParameter);
            }
        } else {
            super.appendUpdateSetParameter(sb, alias, prop, appendParameter);
        }
    }

    private String getOracleGeometryExpression(String parameter, PersistentProperty property) {
        StringBuilder sb = new StringBuilder();
        appendOracleGeometryExpression(sb, property, () -> sb.append(parameter));
        return sb.toString();
    }

    private void appendOracleGeometryExpression(StringBuilder sb, PersistentProperty property, Runnable appendParameter) {
        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        OptionalInt optSrid = annotationMetadata.intValue(Srid.class);
        String converter = annotationMetadata.stringValue(MappedProperty.class, "converter").orElse(null);
        boolean isWkt = GeometryWktConverter.class.getName().equals(converter);
        if (isWkt) {
            sb.append("SDO_UTIL.FROM_WKTGEOMETRY(TO_CHAR(");
        } else {
            sb.append("SDO_UTIL.FROM_GEOJSON(");
        }
        appendParameter.run();
        if (isWkt) {
            sb.append(")");
        }
        if (optSrid.isPresent()) {
            sb.append(", ");
            if (isWkt) {
                sb.append(optSrid.getAsInt());
            } else {
                sb.append("NULL, ").append(optSrid.getAsInt());
            }
        }
        sb.append(")");
    }

    private String getMysqlGeometryExpression(String parameter, PersistentProperty property) {
        StringBuilder sb = new StringBuilder();
        appendMysqlGeometryExpression(sb, property, () -> sb.append(parameter));
        return sb.toString();
    }

    private void appendMysqlGeometryExpression(StringBuilder sb, PersistentProperty property, Runnable appendParameter) {
        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        OptionalInt optSrid = annotationMetadata.intValue(Srid.class);
        String converter = annotationMetadata.stringValue(MappedProperty.class, "converter").orElse(null);
        boolean isWkt = GeometryWktConverter.class.getName().equals(converter);
        if (isWkt) {
            sb.append("ST_GeomFromText(");
        } else {
            sb.append("ST_GeomFromGeoJSON(");
        }
        appendParameter.run();
        if (optSrid.isPresent()) {
            sb.append(", ");
            if (isWkt) {
                sb.append(optSrid.getAsInt()).append(SqlQueryBuilderUtils.MYSQL_WKT_AXIS_ORDER);
            } else {
                sb.append("1, ").append(optSrid.getAsInt());
            }
        }
        sb.append(")");
    }

    private String getSqlServerGeometryExpression(String parameter, PersistentProperty property) {
        StringBuilder sb = new StringBuilder();
        appendSqlServerGeometryExpression(sb, property, () -> sb.append(parameter));
        return sb.toString();
    }

    private void appendSqlServerGeometryExpression(StringBuilder sb, PersistentProperty property, Runnable appendParameter) {
        // since sqlserver doesn't have built-in functions for conversion between
        // json and internal geospatial data type, use always Well-Known Text (WKT) functions
        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        OptionalInt optSrid = annotationMetadata.intValue(Srid.class);

        String geoDataType;
        int defaultSrid;
        if (SqlQueryBuilderUtils.isGeography(annotationMetadata)) {
            geoDataType = "geography";
            defaultSrid = Srid.WGS_84;
        } else {
            geoDataType = "geometry";
            defaultSrid = Srid.WEB_MERCATOR;
        }

        sb.append(geoDataType).append("::STGeomFromText(");
        appendParameter.run();
        sb.append(", ").append(optSrid.orElse(defaultSrid)).append(")");
    }

    private String getPostgresGeometryExpression(String parameter, PersistentProperty property) {
        StringBuilder sb = new StringBuilder();
        appendPostgresGeometryExpression(sb, property, () -> sb.append(parameter));
        return sb.toString();
    }

    private void appendPostgresGeometryExpression(StringBuilder sb, PersistentProperty property, Runnable appendParameter) {
        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        OptionalInt optSrid = annotationMetadata.intValue(Srid.class);
        String converter = annotationMetadata.stringValue(MappedProperty.class, "converter").orElse(null);
        boolean isWkt = GeometryWktConverter.class.getName().equals(converter);
        if (isWkt) {
            sb.append("ST_GeomFromText(");
            appendParameter.run();
            if (optSrid.isPresent()) {
                sb.append(", ").append(optSrid.getAsInt());
            }
            sb.append(")");
        } else {
            if (optSrid.isPresent()) {
                sb.append("ST_SetSRID(");
            }
            sb.append("ST_GeomFromGeoJSON(");
            appendParameter.run();
            sb.append(')');
            if (optSrid.isPresent()) {
                sb.append(", ").append(optSrid.getAsInt()).append(')');
            }
        }
        Optional<String> optDefinition = annotationMetadata.stringValue(MappedProperty.class, "definition");
        boolean isGeography = dialect == Dialect.POSTGRES
            ? SqlQueryBuilderUtils.isGeography(annotationMetadata)
            : optDefinition.filter(SqlQueryBuilderUtils::isGeographyDefinition).isPresent();
        if (isGeography) {
            // convert result of ST_GeomFromText and ST_GeomFromGeoJSON to geography
            sb.append("::geography");
        }
    }

    @Override
    protected void buildJoin(@Nullable String joinType,
                             StringBuilder query,
                             QueryState queryState,
                             PersistentAssociationPath joinAssociation,
                             PersistentEntity associationOwner,
                             String currentJoinAlias,
                             String lastJoinAlias) {
        if (joinType == null) {
            joinType = JoinType.INNER.name();
        }
        Association association = joinAssociation.getAssociation();
        List<Association> joinAssociationsPath = joinAssociation.getAssociations();
        PersistentEntity associatedEntity = association.getAssociatedEntity();
        final boolean escape = shouldEscape(associationOwner);
        String mappedBy = association.getAnnotationMetadata().stringValue(Relation.class, "mappedBy").orElse(null);
        AnnotationValue<JoinColumns> joinColumnsAnnotationValue = association.getAnnotationMetadata().getAnnotation(JoinColumns.class);
        List<AnnotationValue<JoinColumn>> joinColumnValues = joinColumnsAnnotationValue == null ? null : joinColumnsAnnotationValue.getAnnotations(VALUE_MEMBER);
        boolean isManyToMany = association.getKind() == Relation.Kind.MANY_TO_MANY;

        if (isManyToMany || association.getKind() == Relation.Kind.MANY_TO_MANY || (association.isForeignKey() && StringUtils.isEmpty(mappedBy) && CollectionUtils.isEmpty(joinColumnValues))) {
            if (!associatedEntity.hasIdentity()) {
                throw new IllegalArgumentException("Associated entity [" + associatedEntity.getName() + "] defines no ID. Cannot join.");
            }
            if (!associationOwner.hasIdentity()) {
                throw new MappingException("Cannot join on entity [" + associationOwner.getName() + "] that has no declared ID");
            }
            Optional<Association> inverseSide = association.getInverseSide().map(Function.identity());
            Association owningAssociation = inverseSide.orElse(association);
            boolean isAssociationOwner = association.getInverseSide().isEmpty();
            NamingStrategy namingStrategy = associationOwner.getNamingStrategy();
            AnnotationMetadata annotationMetadata = owningAssociation.getAnnotationMetadata();

            List<String> ownerJoinColumns = resolveJoinTableAssociatedColumns(annotationMetadata, isAssociationOwner, associationOwner, namingStrategy);
            List<String> ownerJoinTableColumns = SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata,
                isAssociationOwner, associationOwner, namingStrategy);
            List<String> associationJoinColumns = resolveJoinTableAssociatedColumns(annotationMetadata, !isAssociationOwner, associatedEntity, namingStrategy);
            List<String> associationJoinTableColumns = SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata, !isAssociationOwner, associatedEntity, namingStrategy);
            if (escape) {
                ownerJoinColumns = ownerJoinColumns.stream().map(this::quote).toList();
                ownerJoinTableColumns = ownerJoinTableColumns.stream().map(this::quote).toList();
                associationJoinColumns = associationJoinColumns.stream().map(this::quote).toList();
                associationJoinTableColumns = associationJoinTableColumns.stream().map(this::quote).toList();
            }

            String joinTableSchema = annotationMetadata
                .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, SqlMembers.SCHEMA)
                .orElse(SqlQueryBuilderUtils.getSchemaName(associationOwner));
            if (StringUtils.isNotEmpty(joinTableSchema) && escape) {
                joinTableSchema = quote(joinTableSchema, true);
            }
            String joinTableName = annotationMetadata
                .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "name")
                .orElseGet(() -> getMappedName(namingStrategy, association));
            String joinTableAlias = annotationMetadata
                .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "alias")
                .orElseGet(() -> currentJoinAlias + joinTableName + "_");
            String finalTableName = escape ? quote(joinTableName, true) : joinTableName;
            if (StringUtils.isNotEmpty(joinTableSchema)) {
                finalTableName = joinTableSchema + DOT + finalTableName;
            }
            if (queryState.baseQueryDefinition().persistentEntity().getAnnotationMetadata().hasAnnotation(JsonSubView.class)) {
                query.append(WHERE_CLAUSE);
                if (Objects.equals(joinType, JoinType.LEFT.name()) || isManyToMany) {
                    join(query,
                        queryState,
                        joinType,
                        finalTableName,
                        isManyToMany ? currentJoinAlias : joinTableName,
                        lastJoinAlias,
                        ownerJoinColumns,
                        ownerJoinTableColumns);
                } else {
                    join(query,
                        queryState,
                        joinType,
                        getTableName(associatedEntity),
                        currentJoinAlias,
                        joinTableName,
                        associationJoinTableColumns,
                        associationJoinColumns);
                }
                return;
            } else {
                join(query,
                    queryState,
                    joinType,
                    finalTableName,
                    joinTableAlias,
                    lastJoinAlias,
                    ownerJoinColumns,
                    ownerJoinTableColumns);
                query.append(SPACE);
                join(query,
                    queryState,
                    joinType,
                    getTableName(associatedEntity),
                    currentJoinAlias,
                    joinTableAlias,
                    associationJoinTableColumns,
                    associationJoinColumns);
            }
        } else {
            if (StringUtils.isNotEmpty(mappedBy)) {
                Objects.requireNonNull(mappedBy);
                if (!associationOwner.hasIdentity()) {
                    throw new IllegalArgumentException("Associated entity [" + associationOwner + "] defines no ID. Cannot join.");
                }
                PersistentProperty ownerIdentity = associationOwner.getIdentity();
                PersistentPropertyPath mappedByPropertyPath = associatedEntity.getPropertyPath(mappedBy);
                if (mappedByPropertyPath == null) {
                    throw new MappingException("Foreign key association with mappedBy references a property that doesn't exist [" + mappedBy + "] of entity: " + associatedEntity.getName());
                }
                join(query,
                    joinType,
                    queryState,
                    associatedEntity,
                    associationOwner,
                    lastJoinAlias,
                    currentJoinAlias,
                    new PersistentPropertyPath(joinAssociationsPath, ownerIdentity),
                    mappedByPropertyPath);
            } else {
                if (!associatedEntity.hasIdentity()) {
                    throw new IllegalArgumentException("Associated entity [" + associatedEntity.getName() + "] defines no ID. Cannot join.");
                }
                PersistentProperty associatedProperty = associatedEntity.getIdentity();
                join(query,
                    joinType,
                    queryState,
                    associatedEntity,
                    associationOwner,
                    lastJoinAlias,
                    currentJoinAlias,
                    joinAssociation,
                    new PersistentPropertyPath(List.of(), associatedProperty));
            }
        }

        String additionalWhere = resolveWhereForAnnotationMetadata(currentJoinAlias, associatedEntity.getAnnotationMetadata());
        if (StringUtils.isNotEmpty(additionalWhere)) {
            query.append(LOGICAL_AND).append(additionalWhere);
        }
    }

    private void join(StringBuilder sb,
                      String joinType,
                      QueryState queryState,
                      PersistentEntity associatedEntity,
                      PersistentEntity associationOwner,
                      String leftTableAlias,
                      String rightTableAlias,
                      PersistentPropertyPath leftPropertyPath,
                      PersistentPropertyPath rightPropertyPath) {

        final boolean escape = shouldEscape(associationOwner);
        boolean jsonView = queryState.baseQueryDefinition().persistentEntity().getAnnotationMetadata().hasAnnotation(JsonSubView.class);
        // In a JSON view, the columns of the associated table are quoted like that table, the way schema generation
        // creates it. Other queries keep quoting both sides like the owner's table.
        final boolean escapeAssociated = jsonView ? shouldEscape(associatedEntity) : escape;
        List<String> onLeftColumns = new ArrayList<>();
        List<String> onRightColumns = new ArrayList<>();

        PersistentProperty leftProperty = leftPropertyPath.getProperty();
        PersistentProperty rightProperty = rightPropertyPath.getProperty();

        Association association = null;
        if (leftProperty instanceof Association associationLeft) {
            association = associationLeft;
        } else if (rightProperty instanceof Association associationRight) {
            association = associationRight;
        }
        if (association != null) {
            Optional<Association> inverse = association.getInverseSide().map(Function.identity());
            Association owner = inverse.orElse(association);
            boolean isOwner = leftProperty == owner;
            AnnotationValue<Annotation> joinColumnsHolder = owner.getAnnotationMetadata().getAnnotation(SqlQueryBuilderUtils.ANN_JOIN_COLUMNS);
            if (joinColumnsHolder != null) {
                onLeftColumns.addAll(joinColumnsHolder.getAnnotations(VALUE_MEMBER)
                        .stream()
                        .flatMap(ann -> ann.stringValue(isOwner ? "name" : REFERENCED_COLUMN_NAME).stream())
                        .toList());
                onRightColumns.addAll(joinColumnsHolder.getAnnotations(VALUE_MEMBER)
                        .stream()
                        .flatMap(ann -> ann.stringValue(isOwner ? REFERENCED_COLUMN_NAME : "name").stream())
                        .toList());
            }
        }
        if (onLeftColumns.isEmpty()) {
            PersistentEntityUtils.traversePersistentProperties(leftProperty, (associations, p) -> {
                String column = getMappedName(getNamingStrategy(leftProperty.getOwner()), merge(leftPropertyPath.getAssociations(), associations), p);
                onLeftColumns.add(column);
            });
            if (onLeftColumns.isEmpty()) {
                throw new MappingException("Cannot join on entity [" + leftProperty.getOwner().getName() + "] that has no declared ID");
            }
        }
        if (onRightColumns.isEmpty()) {
            PersistentEntityUtils.traversePersistentProperties(rightProperty, (associations, p) -> {
                String column = getMappedName(getNamingStrategy(rightProperty.getOwner()), merge(rightPropertyPath.getAssociations(), associations), p);
                onRightColumns.add(column);
            });
        }
        if (jsonView) {
            sb.append(WHERE_CLAUSE);
        }
        join(sb,
            queryState,
            joinType,
            getTableName(associatedEntity),
            rightTableAlias,
            leftTableAlias,
            escape ? onLeftColumns.stream().map(this::quote).toList() : onLeftColumns,
            escapeAssociated ? onRightColumns.stream().map(this::quote).toList() : onRightColumns);
    }

    private void join(StringBuilder builder,
                      QueryState queryState,
                      String joinType,
                      String tableName,
                      String tableAlias,
                      String onTableName,
                      List<String> onLeftColumns,
                      List<String> onRightColumns) {

        if (onLeftColumns.size() != onRightColumns.size()) {
            throw new IllegalStateException("Un-matching join columns size: " + onLeftColumns.size() + " != " + onRightColumns.size() + " " + onLeftColumns + ", " + onRightColumns);
        }

        BaseQueryDefinition queryDefinition = queryState.baseQueryDefinition();
        if (!queryDefinition.persistentEntity().getAnnotationMetadata().hasAnnotation(JsonSubView.class)) {
            builder
                .append(joinType)
                .append(tableName)
                .append(SPACE)
                .append(tableAlias);
            if (queryDefinition instanceof SelectQueryDefinition selectQueryDefinition) {
                appendForUpdate(QueryPosition.AFTER_TABLE_NAME, queryState.getAnnotationMetadata(), selectQueryDefinition, builder);
            }
            builder.append(" ON ");
        }

        buildJoinColumnMatchPart(builder, tableAlias, onTableName, onLeftColumns, onRightColumns);
    }

    private void buildJoinColumnMatchPart(StringBuilder builder,
                                          String tableAlias,
                                          String onTableName,
                                          List<String> onLeftColumns,
                                          List<String> onRightColumns) {
        for (int i = 0; i < onLeftColumns.size(); i++) {
            String leftColumn = onLeftColumns.get(i);
            String rightColumn = onRightColumns.get(i);
            builder.append(onTableName)
                .append(DOT)
                .append(leftColumn)
                .append('=')
                .append(tableAlias)
                .append(DOT)
                .append(rightColumn);
            if (i + 1 != onLeftColumns.size()) {
                builder.append(LOGICAL_AND);
            }
        }
    }

    private PersistentAssociationPath createAssociationPath(PersistentEntity entity, Association association) {
        if (entity.getPropertyByName(association.getName()) != null) {
            PersistentProperty property = entity.getPropertyByName(association.getName());
            if (property != null) {
                return new PersistentAssociationPath(
                    new ArrayList<>(),
                    (Association) property
                );
            }
        }
        return new PersistentAssociationPath(
            new ArrayList<>(),
            association
        );
    }

    private QueryState createQueryState(PersistentEntity entity) {
        return new QueryState(new BaseQueryDefinition() {
            @Override
            public PersistentEntity persistentEntity() {
                return entity;
            }

            @Override
            public Predicate predicate() {
                // No extra WHERE; return a no-op predicate for SQL rendering
                return EMPTY_PREDICATE;
            }

            @Override
            public Collection<JoinPath> getJoinPaths() {
                return List.of();
            }

            @Override
            public Optional<JoinPath> getJoinPath(String path) {
                return Optional.empty();
            }
        }, true, true);
    }

    private <T> List<T> merge(List<T> left, List<T> right) {
        if (left.isEmpty()) {
            return right;
        }
        if (right.isEmpty()) {
            return left;
        }
        List<T> associations = new ArrayList<>(left.size() + right.size());
        associations.addAll(left);
        associations.addAll(right);
        return associations;
    }

    private String createSchemaStatement(String schema, boolean escape, boolean supportsDynamicValues) {
        if (getDialect() == Dialect.ORACLE) {
            // An Oracle schema is a user: CREATE SCHEMA does not create one. The identifier is rendered like the
            // schema of the table statements, keeping property placeholders as written
            return SqlSchemaNames.oracleCreateSchemaStatement(escape ? quote(schema, true) : schema, escape);
        }
        return "CREATE SCHEMA " + (escape ? quote(schema, supportsDynamicValues) : schema) + ";";
    }

    @Override
    protected String quote(String persistedName, boolean supportsDynamicValues) {
        return switch (dialect) {
            case MYSQL, H2 -> '`' + persistedName + '`';
            case SQL_SERVER -> '[' + persistedName + ']';
            case ORACLE -> {
                // Oracle requires quoted identifiers to be in upper case
                String result = supportsDynamicValues ? SqlQueryBuilderUtils.mapPersistedName(persistedName, s -> s.toUpperCase(Locale.ENGLISH)) : persistedName.toUpperCase(Locale.ENGLISH);
                yield '"' + result + '"';
            }
            default -> '"' + persistedName + '"';
        };
    }

    @Override
    public String getColumnName(PersistentProperty persistentProperty) {
        return persistentProperty.getPersistedName();
    }

    @Override
    protected void appendForUpdate(QueryPosition queryPosition, AnnotationMetadata annotationMetadata, SelectQueryDefinition definition, StringBuilder queryBuilder) {
        if (definition.isForUpdate()) {
            boolean isSqlServer = Dialect.SQL_SERVER.equals(dialect);
            if (isSqlServer && queryPosition.equals(QueryPosition.AFTER_TABLE_NAME) ||
                !isSqlServer && queryPosition.equals(QueryPosition.END_OF_QUERY)) {
                String lockOption = lockOption(annotationMetadata, definition);
                if (isSqlServer) {
                    queryBuilder.append(lockOption == null ? SQL_SERVER_FOR_UPDATE_CLAUSE : " WITH (UPDLOCK, ROWLOCK, " + lockOption + ")");
                } else {
                    queryBuilder.append(STANDARD_FOR_UPDATE_CLAUSE);
                    if (lockOption != null) {
                        queryBuilder.append(SPACE).append(lockOption);
                    }
                }
            }
        }
    }

    private @Nullable String lockOption(AnnotationMetadata annotationMetadata, SelectQueryDefinition definition) {
        int lockTimeout = annotationMetadata.getAnnotationValuesByType(QueryHint.class).stream()
            .filter(hint -> PersistenceConfiguration.LOCK_TIMEOUT.equals(hint.stringValue("name").orElse(null)))
            .findFirst()
            .flatMap(AnnotationValue::stringValue)
            .map(SqlQueryBuilder::parseLockTimeout)
            .orElse(LOCK_TIMEOUT_WAIT);
        return switch (lockTimeout) {
            case LOCK_TIMEOUT_NO_WAIT -> "NOWAIT";
            case LOCK_TIMEOUT_SKIP_LOCKED -> {
                if (!definition.getJoinPaths().isEmpty()) {
                    throw new IllegalArgumentException("SKIP LOCKED is not supported on a query with joins, because the database would also skip the rows"
                        + " that join a row locked by another transaction");
                }
                yield Dialect.SQL_SERVER.equals(dialect) ? "READPAST" : "SKIP LOCKED";
            }
            // -1, and a positive timeout too: not every dialect has a clause that limits the wait, so the query waits as long as the database does
            default -> null;
        };
    }

    private static int parseLockTimeout(String value) {
        try {
            int lockTimeout = Integer.parseInt(value);
            if (lockTimeout >= LOCK_TIMEOUT_SKIP_LOCKED) {
                return lockTimeout;
            }
        } catch (NumberFormatException _) {
            // Not an integer, so not a lock timeout
        }
        throw new IllegalArgumentException("Unsupported value [" + value + "] of query hint [" + PersistenceConfiguration.LOCK_TIMEOUT
            + "]: use " + LOCK_TIMEOUT_NO_WAIT + " for NOWAIT, " + LOCK_TIMEOUT_SKIP_LOCKED + " for SKIP LOCKED, or " + LOCK_TIMEOUT_WAIT
            + " or a positive timeout to wait");
    }

    @Override
    protected boolean computePropertyPaths() {
        return true;
    }

    @Override
    protected boolean isAliasForBatch(PersistentEntity persistentEntity, AnnotationMetadata annotationMetadata) {
        return isJsonEntity(annotationMetadata, persistentEntity);
    }

    @Override
    public Placeholder formatParameter(int index) {
        DialectConfig dialectConfig = perDialectConfig.get(dialect);
        String name;
        if (dialectConfig != null && dialectConfig.positionalNameFormatter != null) {
            name = String.format(dialectConfig.positionalNameFormatter, index);
        } else {
            name = String.valueOf(index);
        }
        if (dialectConfig != null && dialectConfig.positionalFormatter != null) {
            return new Placeholder(String.format(dialectConfig.positionalFormatter, name), name);
        } else {
            return new Placeholder("?", name);
        }
    }

    /**
     * Selects the default fallback strategy. For a generated value.
     *
     * @param property The Persistent property
     * @return The generated value
     */
    protected GeneratedValue.Type selectAutoStrategy(PersistentProperty property) {
        return defaultSelectAutoStrategy(property.getDataType(), dialect);
    }

    private GeneratedValue.Type defaultSelectAutoStrategy(DataType dataType, Dialect dialect) {
        return SqlSchemaUtils.defaultAutoStrategy(dataType, dialect);
    }

    /**
     * @return The positional parameter format
     */
    public final String positionalParameterFormat() {
        DialectConfig dialectConfig = perDialectConfig.get(dialect);
        if (dialectConfig != null && dialectConfig.positionalFormatter != null) {
            return dialectConfig.positionalFormatter;
        }
        return DEFAULT_POSITIONAL_PARAMETER_MARKER;
    }

    /**
     * Builds the limit and offset clause of a query, honouring {@link ApproximateSearch} on the method.
     *
     * @param limit              The limit
     * @param offset             The offset
     * @param annotationMetadata The annotation metadata of the repository method
     * @return The clause
     * @since 5.3.0
     */
    public String buildLimitAndOffset(long limit, long offset, AnnotationMetadata annotationMetadata) {
        // other dialects ignore @ApproximateSearch, so they and exact Oracle limits keep going through the overload
        // that builders such as the Cosmos one override
        int approximateAccuracy = getDialect() == Dialect.ORACLE ? approximateAccuracy(annotationMetadata) : -1;
        if (approximateAccuracy < 0) {
            return buildLimitAndOffset(limit, offset);
        }
        StringBuilder builder = new StringBuilder();
        appendLimitAndOffset(getDialect(), limit, offset, approximateAccuracy, builder);
        return builder.toString();
    }

    private static int approximateAccuracy(AnnotationMetadata annotationMetadata) {
        // also as the stereotype of a composed annotation
        if (!annotationMetadata.hasStereotype(ApproximateSearch.class)) {
            return -1;
        }
        int accuracy = annotationMetadata.intValue(ApproximateSearch.class, "targetAccuracy").orElse(0);
        if (accuracy < 0 || accuracy > 100) {
            throw new IllegalArgumentException("@ApproximateSearch targetAccuracy must be between 0 and 100, but was " + accuracy);
        }
        return accuracy;
    }

    @Override
    protected void appendLimitAndOrder(AnnotationMetadata annotationMetadata,
                                       SelectQueryDefinition definition,
                                       boolean appendLimit,
                                       boolean appendOrder,
                                       QueryState queryState) {
        if (appendOrder) {
            appendOrder(annotationMetadata, definition, queryState);
        }
        if (appendLimit) {
            int approximateAccuracy = approximateAccuracy(annotationMetadata);
            if (approximateAccuracy < 0) {
                appendLimitAndOffset(getDialect(), definition.limit(), definition.offset(), queryState.getQuery());
            } else {
                appendLimitAndOffset(getDialect(), definition.limit(), definition.offset(), approximateAccuracy, queryState.getQuery());
            }
        }
        Map<Integer, String> parametersInRole = definition.parametersInRole();
       if (parameterInRoleModifiesOrder(parametersInRole) || parameterInRoleModifiesLimit(parametersInRole)) {
            Map.Entry<Integer, String> e = parametersInRole.entrySet().iterator().next();
            queryState.pushParameter(new QueryParameterBinding() {
                @Override
                public String getName() {
                    return e.getValue();
                }

                @Override
                public String getKey() {
                    return "";
                }

                @Override
                public int getParameterIndex() {
                    return e.getKey();
                }

                @Override
                public DataType getDataType() {
                    return DataType.OBJECT;
                }

                @Override
                public boolean isExpandable() {
                    return true;
                }

                @Override
                public String getRole() {
                    return e.getValue();
                }

                @Override
                @Nullable
                public String getTableAlias() {
                    // The un-normalized alias is stored so that the runtime can re-derive the very
                    // same join aliases that were generated into the query. buildPropertyByName
                    // normalizes it again before using it on its own.
                    String rootAlias = queryState.getRootAliasSource();
                    return StringUtils.isNotEmpty(rootAlias) ? rootAlias : null;
                }
            });
        }
    }

    private void appendOrder(AnnotationMetadata annotationMetadata, SelectQueryDefinition definition, QueryState queryState) {
        List<Order> orders = definition.order();
        if (getDialect() == Dialect.SQL_SERVER && orders.isEmpty() && (definition.limit() > 0 || definition.offset() > 0)) {
            PersistentEntity persistentEntity = definition.persistentEntity();
            if (!persistentEntity.hasIdentity()) {
                throw new DataAccessException("Pagination requires an entity ID on SQL Server");
            }
            PersistentProperty identity = persistentEntity.getIdentity();
            orders = List.of(new DefaultOrder<>(new DefaultPersistentPropertyPath<>(identity, List.of()), true, false));
        }
        appendOrder(annotationMetadata, orders, queryState);
    }

    private <T> void addToCollectionIfNotContains(Collection<T> collection, T item) {
        if (collection.contains(item)) {
            return;
        }
        collection.add(item);
    }

    private static final class DialectConfig {
        @Nullable
        Boolean escapeQueries;
        @Nullable
        String positionalFormatter;
        @Nullable
        String positionalNameFormatter;
    }

    protected class SqlSelectionVisitor extends AbstractSqlLikeQueryBuilder.SqlSelectionVisitor {

        public SqlSelectionVisitor(QueryState queryState, AnnotationMetadata annotationMetadata, boolean distinct) {
            super(queryState, annotationMetadata, distinct);
        }

        @Override
        protected void appendRowCount(String logicalName) {
            query.append("COUNT(*)");
        }

        @Override
        protected void appendRowCountDistinct(String logicalName) {
            query.append("COUNT(DISTINCT(");
            // If id is composite identity or embedded id then we need to do CONCAT
            // all id properties. It is safe as none portion of such id should be null
            // For regular single field id we just select that field COUNT(DISTINCT(id_field))
            // and we are doing CONCAT because COUNT(DISTINCT *) is not supported
            if (entity.hasCompositeIdentity()) {
                appendConcatProperties(List.of(entity.getCompositeIdentity()));
            } else if (entity.hasIdentity()) {
                List<PersistentProperty> identityProperties = entity.getIdentityProperties();
                if (identityProperties.isEmpty()) {
                    throw new IllegalArgumentException(CANNOT_QUERY_ON_ID_WITH_ENTITY_THAT_HAS_NO_ID);
                }
                long count = identityProperties.stream().mapToInt(PersistentEntityUtils::countPersistentProperties).sum();
                if (count > 1) {
                    appendConcatProperties(identityProperties);
                } else {
                    for (PersistentProperty identity : identityProperties) {
                        appendPropertyProjection(asQueryPropertyPath(tableAlias, identity));
                    }
                }
            } else {
                throw new IllegalArgumentException(CANNOT_QUERY_ON_ID_WITH_ENTITY_THAT_HAS_NO_ID);
            }
            query.append("))");
        }

        private void appendConcatProperties(List<PersistentProperty> properties) {
            query.append(" CONCAT(");
            for (Iterator<PersistentProperty> iterator = properties.iterator(); iterator.hasNext();) {
                PersistentProperty identity = iterator.next();
                appendPropertyProjection(asQueryPropertyPath(tableAlias, identity));
                if (iterator.hasNext()) {
                    query.append(COMMA);
                }
            }
            query.append(CLOSE_BRACKET);
        }

        @Override
        protected void selectAllColumnsAndJoined() {
            selectAllColumns(annotationMetadata, entity, tableAlias);

            Collection<JoinPath> allPaths = queryState.baseQueryDefinition().getJoinPaths();
            selectAllColumnsFromJoinPaths(allPaths, null);
        }

        @Internal
        @Override
        protected void selectAllColumnsFromJoinPaths(Collection<JoinPath> allPaths,
                                                     @Nullable
                                                     Map<JoinPath, String> joinAliasOverride) {
            if (CollectionUtils.isEmpty(allPaths)) {
                return;
            }

            List<JoinPath> joinPaths = allPaths.stream().filter(jp -> jp.getJoinType().isFetch()).collect(Collectors.toList());
            Collections.reverse(joinPaths);

            if (CollectionUtils.isEmpty(joinPaths)) {
                return;
            }
            for (JoinPath joinPath : joinPaths) {
                Association association = joinPath.getAssociation();
                if (association.isEmbedded()) {
                    // joins on embedded don't make sense
                    continue;
                }

                PersistentEntity associatedEntity = association.getAssociatedEntity();
                NamingStrategy namingStrategy = getNamingStrategy(associatedEntity);

                String joinAlias = joinAliasOverride == null ? getAliasName(joinPath) : joinAliasOverride.get(joinPath);
                Objects.requireNonNull(joinAlias);
                String joinPathAlias = getPathOnlyAliasName(joinPath);

                query.append(COMMA);

                boolean includeIdentity = association.isForeignKey();
                // Columns shared with the identity can be skipped only when the identity is selected as well
                Set<String> identityColumns = includeIdentity && computePropertyPaths()
                    ? SqlQueryBuilderUtils.getIdentityColumns(associatedEntity, namingStrategy)
                    : Collections.emptySet();
                // in the case of a foreign key association the ID is not in the table,
                // so we need to retrieve it
                PersistentEntityUtils.traversePersistentProperties(associatedEntity, includeIdentity, true, (propertyAssociations, prop) -> {
                    if (SqlQueryBuilderUtils.isSharedIdentityColumn(identityColumns, propertyAssociations, getMappedName(namingStrategy, propertyAssociations, prop))) {
                        // The column is already selected by the identity
                        return;
                    }

                    String transformed = getDataTransformerReadValue(joinAlias, prop).orElse(null);
                    String columnAlias = getColumnAlias(prop);
                    String columnName;
                    if (computePropertyPaths()) {
                        columnName = getMappedName(namingStrategy, propertyAssociations, prop);
                    } else {
                        columnName = asPath(propertyAssociations, prop);
                    }

                    if (StringUtils.isEmpty(columnAlias)) {
                        columnAlias = joinPathAlias + columnName;
                    }
                    String qualifiedColumn = joinAlias + DOT + (queryState.shouldEscape() ? quote(columnName) : columnName);
                    if (transformed != null) {
                        query.append(transformed);
                    } else if (isJsonOrWktGeometry(prop)) {
                        query.append(getGeometryFunction(qualifiedColumn, prop));
                    } else {
                        query.append(qualifiedColumn);
                    }
                    query.append(AS_CLAUSE)
                            .append(columnAlias)
                            .append(COMMA);
                });
                query.setLength(query.length() - 1);
            }
        }

        /**
         * Selects all columns for the given entity and alias.
         *
         * @param annotationMetadata The annotation metadata
         * @param entity             The entity
         * @param alias              The alias
         */
        @Override
        public void selectAllColumns(AnnotationMetadata annotationMetadata, PersistentEntity entity, @Nullable String alias) {
            if (canUseWildcardForSelect(annotationMetadata, entity)) {
                selectAllColumns(query, alias);
                return;
            }
            boolean escape = shouldEscape(entity);
            NamingStrategy namingStrategy = getNamingStrategy(entity);
            Set<String> identityColumns = SqlQueryBuilderUtils.getIdentityColumns(entity, namingStrategy);
            int length = query.length();
            PersistentEntityUtils.traversePersistentProperties(entity, (associations, property) -> {
                if (!SqlQueryBuilderUtils.isSharedIdentityColumn(identityColumns, associations, getMappedName(namingStrategy, associations, property))) {
                    appendProperty(query, associations, property, namingStrategy, alias, escape);
                }
            });
            int newLength = query.length();
            if (newLength == length) {
                selectAllColumns(query, alias);
            } else {
                query.setLength(newLength - 1);
            }
        }

        /**
         * Appends '*' symbol (meaning all columns selection) to the string builder representing query.
         *
         * @param sb    the string builder representing query
         * @param alias an alias, if not null will be apended with '.' before '*' symbol
         */
        private void selectAllColumns(StringBuilder sb, @Nullable String alias) {
            if (alias != null) {
                sb.append(alias).append(DOT);
            }
            sb.append("*");
        }

        private boolean canUseWildcardForSelect(AnnotationMetadata annotationMetadata, PersistentEntity entity) {
            if (isJsonEntity(annotationMetadata, entity)) {
                return true;
            }
            return Stream.concat(entity.getIdentityProperties().stream(), entity.getPersistentProperties().stream())
                .flatMap(SqlQueryBuilderUtils::flatMapEmbedded)
                .noneMatch(pp -> {
                    if (pp instanceof Association association) {
                        return !association.isForeignKey();
                    }
                    return true;
                });
        }

    }

    /**
     * Default implementation of {@link ReturningSelectionVisitor} used by {@link SqlQueryBuilder}
     * to render the projection for SQL RETURNING clauses (INSERT/UPDATE/DELETE).
     * <p>
     * In addition to emitting the selection into the SQL buffer, this visitor collects:
     * <ul>
     *   <li>Unescaped column names in declaration order via {@link #getUnescapedColumns()}</li>
     *   <li>Result column data types via {@link #getResultColumnTypes()}</li>
     * </ul>
     * The collected metadata is used by dialects such as Oracle that require {@code RETURNING ... INTO}
     * OUT parameters instead of a result set.
     * <p>
     * This type is not thread-safe and is intended for per-query use only.
     * It is an internal implementation detail and not part of the public API.
     *
     * @see SqlQueryBuilder#createReturningSelectionVisitor(AnnotationMetadata, QueryState, boolean)
     * @see ReturningSelectionVisitor
     */
    @Internal
    protected final class DefaultReturningSelectionVisitor extends SqlSelectionVisitor implements ReturningSelectionVisitor {
        private final List<String> unescapedColumns = new ArrayList<>();
        private final List<DataType> resultColumnTypes = new ArrayList<>();

        DefaultReturningSelectionVisitor(QueryState queryState, AnnotationMetadata annotationMetadata, boolean distinct) {
            super(queryState, annotationMetadata, distinct);
        }

        @Override
        public List<String> getUnescapedColumns() {
            return unescapedColumns;
        }

        @Override
        public List<DataType> getResultColumnTypes() {
            return resultColumnTypes;
        }

        @Override
        public void selectAllColumns(AnnotationMetadata annotationMetadata, PersistentEntity entity, @Nullable String alias) {
            // Mirror base behavior, but also collect unescaped column names and types for OUT parameter metadata
            boolean escape = shouldEscape(entity);
            NamingStrategy namingStrategy = getNamingStrategy(entity);
            Set<String> identityColumns = SqlQueryBuilderUtils.getIdentityColumns(entity, namingStrategy);
            int length = query.length();
            PersistentEntityUtils.traversePersistentProperties(entity, (associations, property) -> {
                String columnName = getMappedName(namingStrategy, associations, property);
                if (SqlQueryBuilderUtils.isSharedIdentityColumn(identityColumns, associations, columnName)) {
                    // The column is already returned by the identity
                    return;
                }
                appendProperty(query, associations, property, namingStrategy, alias, escape);
                unescapedColumns.add(columnName);
                resultColumnTypes.add(property.getDataType());
            });
            int newLength = query.length();
            if (newLength == length) {
                // Fallback to wildcard if no properties were appended (shouldn't normally happen for non-JSON entities)
                if (alias != null) {
                    query.append(alias).append(DOT);
                }
                query.append("*");
            } else {
                query.setLength(newLength - 1);
            }
        }

        @Override
        protected void appendPropertyProjection(QueryPropertyPath propertyPath) {
            boolean jsonEntity = isJsonEntity(annotationMetadata, entity);
            if (!computePropertyPaths() || jsonEntity) {
                // Delegate to default rendering; collect best-effort name/type
                super.appendPropertyProjection(propertyPath);
                PersistentProperty prop = propertyPath.getPropertyPath().getProperty();
                unescapedColumns.add(prop.getPersistedName());
                resultColumnTypes.add(prop.getDataType());
                return;
            }
            String tableAlias = propertyPath.getTableAlias();
            boolean escape = propertyPath.shouldEscape();
            NamingStrategy namingStrategy = propertyPath.getNamingStrategy();
            boolean[] needsTrimming = {false};
            int[] propertiesCount = new int[1];

            PersistentEntityUtils.traversePersistentProperties(propertyPath.getAssociations(), propertyPath.getProperty(), traverseEmbedded(), (associations, property) -> {
                appendProperty(query, associations, property, namingStrategy, tableAlias, escape, null, StringUtils.isNotEmpty(columnAlias));
                unescapedColumns.add(getMappedName(namingStrategy, associations, property));
                resultColumnTypes.add(property.getDataType());
                needsTrimming[0] = true;
                propertiesCount[0]++;
            });
            if (needsTrimming[0]) {
                query.setLength(query.length() - 1);
            }
            if (StringUtils.isNotEmpty(columnAlias)) {
                if (propertiesCount[0] > 1) {
                    throw new IllegalStateException("Cannot apply a column alias: " + columnAlias + " with expanded property: " + propertyPath);
                }
                if (propertiesCount[0] == 1) {
                    query.append(AS_CLAUSE).append(columnAlias);
                }
            }
        }
    }

}
