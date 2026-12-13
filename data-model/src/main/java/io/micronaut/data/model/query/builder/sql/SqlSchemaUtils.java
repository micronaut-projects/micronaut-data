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
package io.micronaut.data.model.query.builder.sql;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.annotation.VectorIndexType;
import io.micronaut.data.model.runtime.convert.DatabaseType;
import io.micronaut.core.util.ArgumentUtils;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.Duplicated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Index;
import io.micronaut.data.annotation.Indexes;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.JsonView;
import io.micronaut.data.annotation.VectorIndex;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.Reservable;
import io.micronaut.data.annotation.Sharded;
import io.micronaut.data.annotation.Srid;
import io.micronaut.data.annotation.VectorShape;
import io.micronaut.data.annotation.sql.SqlMembers;
import io.micronaut.data.exceptions.MappingException;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.geo.Geometry;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.model.runtime.convert.SqlColumnDefinitionProvider;
import io.micronaut.data.model.naming.NamingStrategy;
import io.micronaut.data.model.runtime.convert.SqlIndexDefinitionProvider;
import io.micronaut.data.model.schema.sql.SqlColumnMapping;
import io.micronaut.data.model.schema.sql.SqlColumnMapping.ReservableOptions;
import io.micronaut.data.model.schema.sql.SqlColumnMapping.SqlCheckConstraint;
import io.micronaut.data.model.schema.sql.SqlDbType;
import io.micronaut.data.model.schema.sql.SqlIndexMapping;
import io.micronaut.data.model.schema.sql.SqlJsonViewMapping;
import io.micronaut.data.model.schema.sql.SqlSequenceMapping;
import io.micronaut.data.model.schema.sql.SqlTableDistribution;
import io.micronaut.data.model.schema.sql.SqlTableMapping;
import io.micronaut.data.model.schema.sql.metadata.VectorIndexMetadata;
import io.micronaut.data.model.vector.BinaryVector;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.annotation.Annotation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Blob;
import java.sql.Clob;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.micronaut.core.annotation.AnnotationMetadata.VALUE_MEMBER;
import static io.micronaut.data.annotation.GeneratedValue.Type.AUTO;

/**
 * Utility class providing methods for working with SQL schema definitions.
 *
 * @author radovanradic
 * @since 4.13.0
 */
@Internal
public final class SqlSchemaUtils {

    // Table and column metadata columns
    public static final String TABLE_TYPE = "TABLE";
    public static final String TABLE_CATALOG_COLUMN = "TABLE_CAT";
    public static final String TABLE_SCHEMA_COLUMN = "TABLE_SCHEM";
    public static final String TABLE_NAME_COLUMN = "TABLE_NAME";
    public static final String COLUMN_NAME_COLUMN = "COLUMN_NAME";
    public static final String DATA_TYPE_COLUMN = "DATA_TYPE";
    public static final String TYPE_NAME_COLUMN = "TYPE_NAME";
    public static final String COLUMN_SIZE_COLUMN = "COLUMN_SIZE";
    public static final String DECIMAL_DIGITS_COLUMN = "DECIMAL_DIGITS";
    public static final String NULLABLE_COLUMN = "NULLABLE";

    static final String LIST_ANNOTATION_SUFFIX = "$List";

    private static final Logger LOG = LoggerFactory.getLogger(SqlSchemaUtils.class);

    private static final int MAX_CONSTRAINT_NAME_LENGTH = 128;
    private static final int CONSTRAINT_NAME_HASH_LENGTH = 12;
    // The lowest common identifier length limit (Oracle before 12.2)
    private static final int MAX_SHORT_CONSTRAINT_NAME_LENGTH = 30;
    private static final int SHORT_CONSTRAINT_NAME_HASH_LENGTH = 8;
    // A PostgreSQL identifier that can be written unquoted, PostgreSQL folds it to lower case
    private static final String PLACEHOLDER_PREFIX = "${";
    private static final Pattern POSTGRES_UNQUOTED_IDENTIFIER = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_$]*");
    private static final List<String> JPA_TABLE_ANNOTATIONS = List.of("jakarta.persistence.Table", "javax.persistence.Table");
    /**
     * The entity argument name, and the entity member of {@link JsonView} and {@link JsonSubView}.
     */
    private static final String ENTITY = "entity";

    private static final String JAKARTA_SIZE = "jakarta.validation.constraints.Size";
    private static final String JAKARTA_POSITIVE = "jakarta.validation.constraints.Positive";
    private static final String JAVAX_POSITIVE = "javax.validation.constraints.Positive";
    private static final String JAKARTA_POSITIVE_OR_ZERO = "jakarta.validation.constraints.PositiveOrZero";
    private static final String JAVAX_POSITIVE_OR_ZERO = "javax.validation.constraints.PositiveOrZero";
    private static final String JAKARTA_NEGATIVE = "jakarta.validation.constraints.Negative";
    private static final String JAVAX_NEGATIVE = "javax.validation.constraints.Negative";
    private static final String JAKARTA_NEGATIVE_OR_ZERO = "jakarta.validation.constraints.NegativeOrZero";
    private static final String JAVAX_NEGATIVE_OR_ZERO = "javax.validation.constraints.NegativeOrZero";
    private static final String JAKARTA_MIN = "jakarta.validation.constraints.Min";
    private static final String JAVAX_MIN = "javax.validation.constraints.Min";
    private static final String JAKARTA_MAX = "jakarta.validation.constraints.Max";
    private static final String JAVAX_MAX = "javax.validation.constraints.Max";
    private static final String JAKARTA_DECIMAL_MIN = "jakarta.validation.constraints.DecimalMin";
    private static final String JAVAX_DECIMAL_MIN = "javax.validation.constraints.DecimalMin";
    private static final String JAKARTA_DECIMAL_MAX = "jakarta.validation.constraints.DecimalMax";
    private static final String JAVAX_DECIMAL_MAX = "javax.validation.constraints.DecimalMax";

    private static final String ORACLE_GEOM_METADATA_STATEMENT = """
        INSERT INTO USER_SDO_GEOM_METADATA (TABLE_NAME, COLUMN_NAME, DIMINFO, SRID)
        VALUES (
          '%s',
          '%s',
          MDSYS.SDO_DIM_ARRAY(
            MDSYS.SDO_DIM_ELEMENT('X', %s, %s, %s),
            MDSYS.SDO_DIM_ELEMENT('Y', %s, %s, %s)
          ),
          %s
        )""";

    private SqlSchemaUtils() {
    }

    /**
     * Returns SQL table mappings for an entity using no external definition providers.
     *
     * <p>This convenience overload is intended for callers that don't need custom
     * column/index DDL provider extensions.</p>
     *
     * @param entity The entity
     * @param dialect The SQL dialect used to render vendor-specific definitions
     * @return The SQL table definitions for the given entity
     * @since 5.0.0
     */
    @Experimental
    public static List<SqlTableMapping> getSqlTableMappings(PersistentEntity entity,
                                                            Dialect dialect) {
        return getSqlTableMappings(List.of(), entity, dialect);
    }

    /**
     * Returns list of {@link SqlTableMapping} for persistent entity. It will contain main entity table
     * and potentially joined tables.
     *
     * @param definitionProviders the list of DefinitionProvider (column/index DDL providers)
     * @param entity The entity
     * @param dialect The SQL dialect used to render vendor-specific definitions.
     * @return The SQL table definitions for the given entity
     * @since 5.0.0
     */
    @Experimental
    @SuppressWarnings("java:S3776")
    public static List<SqlTableMapping> getSqlTableMappings(List<DefinitionProvider> definitionProviders,
                                                            PersistentEntity entity,
                                                            Dialect dialect) {
        ArgumentUtils.requireNonNull(ENTITY, entity);

        final String tableName = entity.getPersistedName();
        String schema = SqlQueryBuilderUtils.getSchemaName(entity);
        boolean escape = entity.getAnnotationMetadata().booleanValue(MappedEntity.class, "escape").orElse(true);

        List<SqlTableMapping> tables = new ArrayList<>();

        Collection<Association> foreignKeyAssociations = SqlQueryBuilderUtils.getJoinTableAssociations(entity);

        List<SqlColumnDefinitionProvider> sqlColumnDefinitionProviders = definitionProviders.stream().filter(SqlColumnDefinitionProvider.class::isInstance).map(x -> (SqlColumnDefinitionProvider) x).toList();
        List<SqlIndexDefinitionProvider> sqlIndexDefinitionProviders = definitionProviders.stream().filter(SqlIndexDefinitionProvider.class::isInstance).map(x -> (SqlIndexDefinitionProvider) x).toList();

        NamingStrategy namingStrategy = entity.getNamingStrategy();
        if (CollectionUtils.isNotEmpty(foreignKeyAssociations)) {
            for (Association association : foreignKeyAssociations) {
                PersistentEntity associatedEntity = association.getAssociatedEntity();

                Optional<Association> inverseSide = association.getInverseSide().map(Function.identity());
                Association owningAssociation = inverseSide.orElse(association);
                AnnotationMetadata annotationMetadata = owningAssociation.getAnnotationMetadata();

                String joinTableName = annotationMetadata
                    .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "name")
                    .orElseGet(() ->
                        namingStrategy.mappedName(association));
                String joinTableSchema = annotationMetadata.stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, SqlMembers.SCHEMA).orElse(null);
                if (!StringUtils.isNotEmpty(joinTableSchema)) {
                    joinTableSchema = schema;
                }
                List<PersistentPropertyPath> leftProperties = new ArrayList<>();
                List<PersistentPropertyPath> rightProperties = new ArrayList<>();
                boolean isAssociationOwner = inverseSide.isEmpty();
                List<String> leftJoinTableColumns = SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata,
                    isAssociationOwner, entity, namingStrategy);
                List<String> rightJoinTableColumns = SqlQueryBuilderUtils.resolveJoinTableJoinColumns(annotationMetadata,
                    !isAssociationOwner, association.getAssociatedEntity(), namingStrategy);
                PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), entity.getIdentity(), (associations1, property3)
                    -> leftProperties.add(PersistentPropertyPath.of(associations1, property3, "")));
                PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), associatedEntity.getIdentity(), (associations, property)
                    -> rightProperties.add(PersistentPropertyPath.of(associations, property, "")));
                List<SqlColumnMapping> joinColumns = new ArrayList<>();
                addJoinTableColumns(sqlColumnDefinitionProviders, entity, namingStrategy, leftProperties, leftJoinTableColumns, dialect, joinColumns);
                addJoinTableColumns(sqlColumnDefinitionProviders, entity, namingStrategy, rightProperties, rightJoinTableColumns, dialect, joinColumns);
                SqlTableMapping joinTable = new SqlTableMapping(joinTableSchema, joinTableName, escape, SqlTableMapping.TableType.JOIN, joinColumns, Collections.emptyList());
                tables.add(joinTable);
            }
        }

        List<PersistentProperty> identities = entity.getIdentityProperties();
        List<SqlColumnMapping> primaryKeyColumns = getPrimaryKeyColumns(sqlColumnDefinitionProviders, identities, namingStrategy, tableName, dialect);

        List<SqlColumnMapping> columns = new ArrayList<>();

        if (entity.hasVersion()) {
            PersistentProperty version = entity.getVersion();
            if (!version.isGenerated()) {
                String columnName = namingStrategy.mappedName(Collections.emptyList(), version);
                SqlColumnMapping column = getColumnDefinition(sqlColumnDefinitionProviders, version, columnName, tableName, false, true, false, dialect);
                columns.add(column);
            }
        }

        Set<String> identityColumns = SqlQueryBuilderUtils.getIdentityColumns(entity, namingStrategy);
        BiConsumer<List<Association>, PersistentProperty> addColumn = (associations, property) -> {
            String columnName = namingStrategy.mappedName(associations, property);
            if (SqlQueryBuilderUtils.isSharedIdentityColumn(identityColumns, associations, columnName)) {
                // The column is already defined by the identity
                return;
            }
            SqlColumnMapping column = getColumnDefinition(sqlColumnDefinitionProviders, property, columnName, tableName, false, isRequired(associations, property),
                !SqlQueryBuilderUtils.isNotForeign(associations), dialect);
            columns.add(column);
        };

        for (PersistentProperty prop : entity.getPersistentProperties()) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), prop, addColumn);
        }

        List<SqlSequenceMapping> sequences = getSqlSequenceMappings(identities, namingStrategy);
        List<String> auxiliaryStatements = getAuxiliaryStatements(entity, tableName, namingStrategy, dialect);
        List<SqlIndexMapping> indexes = getSqlIndexMappings(entity, dialect, sqlIndexDefinitionProviders);
        List<SqlIndexMapping> uniqueConstraints = getSqlUniqueConstraintMappings(entity,
            isPrimaryKeyDeclared(primaryKeyColumns, dialect) ? primaryKeyColumns.stream().map(SqlColumnMapping::getName).toList() : List.of(),
            Stream.concat(primaryKeyColumns.stream(), columns.stream()).map(SqlColumnMapping::getName).toList(),
            indexes);
        // The unique constraints are only created when enabled, they are checked when the statements are built
        validateReservableColumns(entity, primaryKeyColumns, columns, indexes);

        SqlTableDistribution distribution = getTableDistribution(entity, indexes);

        SqlTableMapping table = new SqlTableMapping(schema, tableName, escape, SqlTableMapping.TableType.MAIN, primaryKeyColumns, columns, sequences,
            indexes, auxiliaryStatements, uniqueConstraints, distribution);
        tables.add(table);
        return tables;
    }

    /**
     * Validates the {@link Sharded} and {@link Duplicated} annotations of an entity.
     *
     * @param entity The entity
     * @param parent The entity named by {@link Sharded#parent()}, if any
     * @throws MappingException if the annotations cannot generate a valid table
     * @since 5.3
     */
    public static void validateTableDistribution(PersistentEntity entity, @Nullable PersistentEntity parent) {
        AnnotationMetadata annotationMetadata = entity.getAnnotationMetadata();
        boolean sharded = annotationMetadata.hasAnnotation(Sharded.class);
        boolean duplicated = annotationMetadata.hasAnnotation(Duplicated.class);
        if (sharded && duplicated) {
            throw new MappingException("Entity [" + entity.getName() + "] cannot be both @Sharded and @Duplicated");
        }
        if (!sharded && !duplicated) {
            return;
        }
        Collection<Association> joinTableAssociations = SqlQueryBuilderUtils.getJoinTableAssociations(entity);
        if (!joinTableAssociations.isEmpty()) {
            throw new MappingException("The association [" + joinTableAssociations.iterator().next().getName() + "] of entity [" + entity.getName()
                + "] needs a join table, which is not supported for @Sharded and @Duplicated entities");
        }
        if (!sharded) {
            return;
        }
        if (annotationMetadata.stringValue(Sharded.class, "tablespaceSet").filter(StringUtils::isNotEmpty).isEmpty()) {
            throw new MappingException("Sharded entity [" + entity.getName() + "] must name a tablespace set, since Oracle has no default for sharded tables");
        }
        if (parent != null) {
            validateShardingParent(entity, parent);
        }
        List<String> keyColumns = getShardingKeyColumns(entity, parent);
        if (keyColumns.isEmpty()) {
            throw new MappingException("Sharded entity [" + entity.getName() + "] must have a primary key or a sharding key");
        }
        validateShardingKeyInPrimaryKey(entity, keyColumns);
        validateGeneratedShardingKey(entity, keyColumns);
    }

    /**
     * Orders entities for dropping their tables, with the child tables of a table family before its root tables.
     *
     * @param entities The entities
     * @return The entities in the order to drop their tables
     * @since 5.3
     */
    public static PersistentEntity[] orderForDrop(PersistentEntity[] entities) {
        return Arrays.stream(entities)
            .sorted(Comparator.comparing(entity -> !hasShardingParent(entity)))
            .toArray(PersistentEntity[]::new);
    }

    private static void validateShardingParent(PersistentEntity entity, PersistentEntity parent) {
        if (!parent.getAnnotationMetadata().hasAnnotation(Sharded.class)) {
            throw new MappingException("The parent [" + parent.getName() + "] of sharded entity [" + entity.getName() + "] must be @Sharded");
        }
        if (hasShardingParent(parent)) {
            throw new MappingException("The parent [" + parent.getName() + "] of sharded entity [" + entity.getName()
                + "] must be the root table of the table family, without a parent");
        }
    }

    private static void validateShardingKeyInPrimaryKey(PersistentEntity entity, List<String> keyColumns) {
        Set<String> primaryKeyColumns = getIdentityColumnNames(entity).stream().map(column -> column.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        for (String keyColumn : keyColumns) {
            if (!primaryKeyColumns.contains(keyColumn.toUpperCase(Locale.ROOT))) {
                throw new MappingException("The sharding key column [" + keyColumn + "] of entity [" + entity.getName()
                    + "] must be part of its primary key");
            }
        }
    }

    private static void validateGeneratedShardingKey(PersistentEntity entity, List<String> keyColumns) {
        NamingStrategy namingStrategy = entity.getNamingStrategy();
        for (PersistentProperty identity : entity.getIdentityProperties()) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), identity, (associations, property) -> {
                if (!property.isGenerated()) {
                    return;
                }
                if (property.getAnnotationMetadata().enumValue(GeneratedValue.class, GeneratedValue.Type.class).orElse(null) == GeneratedValue.Type.IDENTITY) {
                    throw new MappingException("The property [" + property.getName() + "] of sharded entity [" + entity.getName()
                        + "] cannot use an identity column, which Oracle does not allow in a sharded table");
                }
                String column = namingStrategy.mappedName(associations, property);
                if (keyColumns.stream().anyMatch(column::equalsIgnoreCase)) {
                    throw new MappingException("The sharding key column [" + column + "] of entity [" + entity.getName()
                        + "] cannot be generated by the database, since the application needs the key to connect to the shard before the insert");
                }
            });
        }
    }

    private static List<String> getShardingKeyColumns(PersistentEntity entity, @Nullable PersistentEntity parent) {
        List<String> keyColumns = new ArrayList<>();
        NamingStrategy namingStrategy = entity.getNamingStrategy();
        for (String key : entity.getAnnotationMetadata().stringValues(Sharded.class, "key")) {
            PersistentPropertyPath path = entity.getPropertyPath(key);
            if (path == null) {
                throw new MappingException("The sharding key property [" + key + "] does not exist in entity [" + entity.getName() + "]");
            }
            PersistentEntityUtils.traversePersistentProperties(path, (associations, property) ->
                keyColumns.add(namingStrategy.mappedName(associations, property)));
        }
        if (!keyColumns.isEmpty()) {
            return keyColumns;
        }
        return parent != null ? getShardingKeyColumns(parent, null) : getIdentityColumnNames(entity);
    }

    private static List<String> getIdentityColumnNames(PersistentEntity entity) {
        List<String> columns = new ArrayList<>();
        NamingStrategy namingStrategy = entity.getNamingStrategy();
        for (PersistentProperty identity : entity.getIdentityProperties()) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), identity, (associations, property) ->
                columns.add(namingStrategy.mappedName(associations, property)));
        }
        return columns;
    }

    private static boolean hasShardingParent(PersistentEntity entity) {
        return entity.getAnnotationMetadata().stringValue(Sharded.class, "parent").filter(parent -> !"void".equals(parent)).isPresent();
    }

    private static @Nullable SqlTableDistribution getTableDistribution(PersistentEntity entity, List<SqlIndexMapping> indexes) {
        AnnotationMetadata annotationMetadata = entity.getAnnotationMetadata();
        PersistentEntity parent = hasShardingParent(entity)
            ? annotationMetadata.classValue(Sharded.class, "parent").map(PersistentEntity::of).orElse(null)
            : null;
        validateTableDistribution(entity, parent);
        if (annotationMetadata.hasAnnotation(Duplicated.class)) {
            return new SqlTableDistribution(SqlTableDistribution.Type.DUPLICATED, List.of(), null,
                annotationMetadata.stringValue(Duplicated.class, "tablespace").orElse(null));
        }
        if (!annotationMetadata.hasAnnotation(Sharded.class)) {
            return null;
        }
        List<String> keyColumns = getShardingKeyColumns(entity, parent);
        for (SqlIndexMapping index : indexes) {
            if (index.unique() && !containsColumns(index.columns(), keyColumns)) {
                throw new MappingException("The unique index on " + Arrays.toString(index.columns()) + " of sharded entity [" + entity.getName()
                    + "] must contain the sharding key columns " + keyColumns);
            }
        }
        SqlTableDistribution.ParentTable parentTable = parent == null ? null : new SqlTableDistribution.ParentTable(
            SqlQueryBuilderUtils.getSchemaName(parent),
            parent.getPersistedName(),
            parent.getAnnotationMetadata().booleanValue(MappedEntity.class, "escape").orElse(true));
        return new SqlTableDistribution(SqlTableDistribution.Type.SHARDED, keyColumns, parentTable,
            annotationMetadata.stringValue(Sharded.class, "tablespaceSet").orElse(null));
    }

    private static boolean containsColumns(String[] columns, List<String> expected) {
        return expected.stream().allMatch(column -> Arrays.stream(columns).anyMatch(column::equalsIgnoreCase));
    }

    /**
     * Create Join table columns.
     *
     * @param entity The entity
     * @param namingStrategy The naming strategy
     * @param joinProperties The properties that are used for joining (typically left or right identity)
     * @param joinColumns The corresponding columns that are used for joining
     * @param joinTableColumns The resulting columns used for joing table
     * @param dialect The dialect
     */
    private static void addJoinTableColumns(List<SqlColumnDefinitionProvider> sqlColumnDefinitionProviders,
                                            PersistentEntity entity,
                                            NamingStrategy namingStrategy,
                                            List<PersistentPropertyPath> joinProperties,
                                            List<String> joinColumns,
                                            Dialect dialect,
                                            List<SqlColumnMapping> joinTableColumns) {
        if (joinColumns.size() == joinProperties.size()) {
            for (int i = 0; i < joinColumns.size(); i++) {
                PersistentPropertyPath pp = joinProperties.get(i);
                String columnName = joinColumns.get(i);
                joinTableColumns.add(getColumnDefinition(sqlColumnDefinitionProviders, pp.getProperty(), columnName, entity.getPersistedName(), true, true, true, dialect));
            }
        } else {
            for (PersistentPropertyPath pp : joinProperties) {
                String columnName = namingStrategy.mappedJoinTableColumn(entity, pp.getAssociations(), pp.getProperty());
                joinTableColumns.add(getColumnDefinition(sqlColumnDefinitionProviders, pp.getProperty(), columnName, entity.getPersistedName(), true, true, true, dialect));
            }
        }
    }

    private static VectorIndexType.DistanceType vectorIndexDistanceType(AnnotationValue<VectorIndex> vectorIndex, PersistentProperty property) {
        if (!vectorIndex.contains("distanceType") && property.isAssignable(BinaryVector.class)) {
            // Oracle compares binary vectors with HAMMING or JACCARD only, like the derived query default
            return VectorIndexType.DistanceType.HAMMING;
        }
        return vectorIndex.enumValue("distanceType", VectorIndexType.DistanceType.class).orElse(VectorIndexType.DistanceType.COSINE);
    }

    /**
     * Creates a new Column object based on the provided PersistentProperty and other mapped field attributes.
     *
     * @param prop         the PersistentProperty to create the Column for
     * @param column       the name of the column
     * @param primaryKey   whether the column is a primary key
     * @param required     whether the column is required
     * @param isForeign    whether the column is a foreign key
     * @return             a new Column object representing the provided PersistentProperty
     * @throws IllegalStateException if the provided property is an Association
     * @throws MappingException      if the data type of the property is unknown
     */
    @SuppressWarnings({"java:S3776", "java:S107"})
    private static SqlColumnMapping getColumnDefinition(List<SqlColumnDefinitionProvider> columnDefinitionProviders,
                                                        PersistentProperty prop,
                                                        String column,
                                                        String tableName,
                                                        boolean primaryKey,
                                                        boolean required,
                                                        boolean isForeign,
                                                        Dialect dialect) {
        if (prop instanceof Association) {
            throw new IllegalStateException("Association is not supported here");
        }
        AnnotationMetadata annotationMetadata = prop.getAnnotationMetadata();
        String definition = getDefinition(prop, dialect, required);
        boolean reservable = annotationMetadata.hasAnnotation(Reservable.class);
        if (reservable) {
            validateReservableProperty(prop, primaryKey, isForeign, dialect, definition);
        }

        // Resolve Argument for the property (prefer runtime implementation to preserve annotation metadata)
        io.micronaut.core.type.Argument<?> argument;
        if (prop instanceof io.micronaut.data.model.runtime.RuntimePersistentProperty<?> rpp) {
            argument = rpp.getArgument();
        } else {
            // Fallback: best-effort without annotation metadata
            argument = io.micronaut.core.type.Argument.of(Object.class);
        }
        DataType dataType = prop.getDataType();

        // If OBJECT type and no explicit definition yet, consult injected providers
        if (definition == null && dataType == DataType.OBJECT && columnDefinitionProviders != null && !columnDefinitionProviders.isEmpty()) {
            for (SqlColumnDefinitionProvider provider : columnDefinitionProviders) {
                try {
                    if (provider.supports(argument)) {
                        String def = provider.getColumnDefinition(argument, DatabaseType.from(dialect));
                        if (def != null) {
                            definition = required ? def + " NOT NULL" : def;
                            break;
                        }
                    }
                } catch (Exception e) {
                    if (LOG.isDebugEnabled()) {
                        LOG.debug("Ignoring SqlColumnDefinitionProvider [{}] failure while resolving definition for property [{}]",
                            provider.getClass().getName(), prop.getName(), e);
                    }
                }
            }
        }
        boolean autoGenerated = !isForeign && prop.isGenerated();
        GeneratedValue.Type generatedValueType = autoGenerated ? prop.getAnnotationMetadata().enumValue(GeneratedValue.class, GeneratedValue.Type.class)
            .orElse(AUTO) : AUTO;
        OptionalInt optPrecision = SqlQueryBuilderUtils.findPersistenceColumnValue(annotationMetadata, "precision");
        OptionalInt optScale = SqlQueryBuilderUtils.findPersistenceColumnValue(annotationMetadata, "scale");

        if (annotationMetadata.hasAnnotation(JsonAnyGetter.class) || annotationMetadata.hasAnnotation(JsonAnySetter.class)) {
            return new SqlColumnMapping(column, dataType, SqlDbType.JSON_OBJECT, primaryKey, null, required, autoGenerated, generatedValueType, definition);
        }

        SqlDbType dbType = getDbType(prop, definition);

        Integer precision = null;
        Integer scale = null;

        return switch (dataType) {
            case STRING -> {
                int stringLength = annotationMetadata.findAnnotation(JAKARTA_SIZE + LIST_ANNOTATION_SUFFIX)
                    .flatMap(v -> {
                        Optional value = v.getValue(AnnotationValue.class);
                        return (Optional<AnnotationValue<Annotation>>) value;
                    }).map(v -> v.intValue("max"))
                    .orElseGet(() -> SqlQueryBuilderUtils.findPersistenceColumnValue(annotationMetadata, "length"))
                    .orElse(255);

                yield columnMapping(column, tableName, dataType, dbType, new ColumnOptions(stringLength, null, null, null, reservable, prop), required, autoGenerated, generatedValueType, definition);
            }
            case UUID, BOOLEAN, TIMESTAMP, DATE, TIME, LONG, SHORT, BYTE,
                BYTE_ARRAY, STRING_ARRAY, CHARACTER_ARRAY, SHORT_ARRAY, INTEGER_ARRAY,
                LONG_ARRAY, FLOAT_ARRAY, DOUBLE_ARRAY, BOOLEAN_ARRAY, UUID_ARRAY ->
                columnMapping(column, tableName, dataType, dbType, new ColumnOptions(null, null, null, null, reservable, prop), required, autoGenerated, generatedValueType, definition);
            case CHARACTER -> columnMapping(column, tableName, dataType, dbType, new ColumnOptions(1, null, null, null, reservable, prop), required, autoGenerated, generatedValueType, definition);
            case JSON -> new SqlColumnMapping(column, dataType, dbType, null, null, null, required, autoGenerated, generatedValueType,
                definition, prop.getJsonDataType());
            case INTEGER -> {
                if (optPrecision.isPresent()) {
                    precision = optPrecision.getAsInt();
                }
                yield columnMapping(column, tableName, dataType, dbType, new ColumnOptions(null, precision, null, null, reservable, prop), required, autoGenerated, generatedValueType, definition);
            }
            case BIGDECIMAL, FLOAT, DOUBLE -> {
                if (optPrecision.isPresent()) {
                    precision = optPrecision.getAsInt();
                }
                if (optScale.isPresent()) {
                    scale = optScale.getAsInt();
                }
                yield columnMapping(column, tableName, dataType, dbType, new ColumnOptions(null, precision, scale, null, reservable, prop), required, autoGenerated, generatedValueType, definition);
            }
            case DURATION, PERIOD -> new SqlColumnMapping(column, dataType, dbType, null, null, null, required, autoGenerated, generatedValueType,
                definition, null);
            default -> {
                if (StringUtils.isNotEmpty(definition)) {
                    yield columnMapping(column, tableName, dataType, dbType, new ColumnOptions(null, null, null, null, reservable, prop), required, autoGenerated, generatedValueType, definition);
                }
                throw new MappingException("Unable to create table column for property [" + prop.getName() + "] of entity [" + prop.getOwner().getName() + "] with unknown data type: " + dataType);
            }
        };
    }

    @Nullable
    private static String getDefinition(PersistentProperty prop, Dialect dialect, boolean required) {
        AnnotationMetadata annotationMetadata = prop.getAnnotationMetadata();
        Optional<String> definitionOpt = annotationMetadata.stringValue(MappedProperty.class, "definition");
        if (definitionOpt.isPresent()) {
            return definitionOpt.get();
        }
        if (prop.isAssignable(Geometry.class)) {
            String definition = null;
            if (dialect == Dialect.ORACLE) {
                definition = "SDO_GEOMETRY";
            } else if ((dialect == Dialect.POSTGRES || dialect == Dialect.SQL_SERVER)
                && SqlQueryBuilderUtils.isGeography(annotationMetadata)) {
                definition = "GEOGRAPHY";
            } else if (dialect == Dialect.MYSQL
                || dialect == Dialect.POSTGRES
                || dialect == Dialect.H2
                || dialect == Dialect.SQL_SERVER) {
                definition = "GEOMETRY";
            }
            if (definition != null) {
                if (required) {
                    definition += " NOT NULL";
                }
                return definition;
            }
        }
        return null;
    }

    @SuppressWarnings("java:S107")
    private static SqlColumnMapping columnMapping(String column,
                                                  String tableName,
                                                  DataType dataType,
                                                  SqlDbType dbType,
                                                  ColumnOptions columnOptions,
                                                  boolean required,
                                                  boolean autoGenerated,
                                                  GeneratedValue.Type generatedValueType,
                                                  @Nullable String definition) {
        List<SqlCheckConstraint> checkConstraints = columnOptions.reservable ? deriveNumericChecks(columnOptions.property, column, tableName) : List.of();
        ReservableOptions reservableOptions = new ReservableOptions(columnOptions.reservable, checkConstraints);
        return new SqlColumnMapping(column, dataType, dbType, columnOptions.length, columnOptions.precision, columnOptions.scale, required, autoGenerated,
            generatedValueType, definition, columnOptions.jsonDataType, reservableOptions);
    }

    private static void validateReservableProperty(PersistentProperty property,
                                                   boolean primaryKey,
                                                   boolean foreign,
                                                   Dialect dialect,
                                                   @Nullable String definition) {
        if (dialect != Dialect.ORACLE) {
            throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] is only supported for Oracle");
        }
        if (!property.getDataType().isNumeric()) {
            throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] must be numeric");
        }
        if (primaryKey) {
            throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] cannot be a primary key");
        }
        if (property.isGenerated()) {
            throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] cannot be generated");
        }
        if (foreign) {
            throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] cannot be a foreign key");
        }
        if (StringUtils.isNotEmpty(definition)) {
            throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] cannot use a custom column definition");
        }
    }

    private static void validateReservableColumns(PersistentEntity entity,
                                                  List<SqlColumnMapping> primaryKeyColumns,
                                                  List<SqlColumnMapping> columns,
                                                  List<SqlIndexMapping> indexes) {
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property instanceof Association && property.getAnnotationMetadata().hasAnnotation(Reservable.class)) {
                throw new MappingException("@Reservable property [" + property.getOwner().getName() + "." + property.getName() + "] cannot be a relationship property");
            }
        }
        List<SqlColumnMapping> reservableColumns = columns.stream().filter(SqlColumnMapping::isReservable).toList();
        if (reservableColumns.isEmpty()) {
            return;
        }
        if (CollectionUtils.isEmpty(primaryKeyColumns)) {
            throw new MappingException("Entity [" + entity.getName() + "] with @Reservable properties must have a primary key");
        }
        if (reservableColumns.size() > 10) {
            throw new MappingException("Entity [" + entity.getName() + "] cannot declare more than 10 @Reservable properties");
        }
        Set<String> reservableNames = reservableColumns.stream().map(SqlColumnMapping::getName).collect(Collectors.toSet());
        for (PersistentProperty property : entity.getPersistentProperties()) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), property, (associations, persistentProperty) -> {
                if (persistentProperty.getAnnotationMetadata().hasAnnotation(Reservable.class)
                    && persistentProperty.getAnnotationMetadata().hasAnnotation(Index.class)) {
                    throw new MappingException("@Reservable property [" + persistentProperty.getOwner().getName() + "." + persistentProperty.getName() + "] cannot be indexed");
                }
            });
        }
        indexes.stream()
            .flatMap(index -> Arrays.stream(index.columns()))
            .filter(reservableNames::contains)
            .findFirst()
            .ifPresent(column -> {
                throw new MappingException("@Reservable column [" + column + "] of entity [" + entity.getName() + "] cannot be indexed");
            });
    }

    private static List<SqlCheckConstraint> deriveNumericChecks(PersistentProperty property, String columnName, String tableName) {
        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        List<SqlCheckConstraint> constraints = new ArrayList<>();
        if (hasConstraint(annotationMetadata, JAKARTA_POSITIVE, JAVAX_POSITIVE)) {
            addCheck(constraints, columnName, tableName, ">", "0");
        }
        if (hasConstraint(annotationMetadata, JAKARTA_POSITIVE_OR_ZERO, JAVAX_POSITIVE_OR_ZERO)) {
            addCheck(constraints, columnName, tableName, ">=", "0");
        }
        if (hasConstraint(annotationMetadata, JAKARTA_NEGATIVE, JAVAX_NEGATIVE)) {
            addCheck(constraints, columnName, tableName, "<", "0");
        }
        if (hasConstraint(annotationMetadata, JAKARTA_NEGATIVE_OR_ZERO, JAVAX_NEGATIVE_OR_ZERO)) {
            addCheck(constraints, columnName, tableName, "<=", "0");
        }
        getConstraintAnnotations(annotationMetadata, JAKARTA_MIN, JAVAX_MIN).stream()
            .flatMap(annotation -> annotation.longValue(VALUE_MEMBER).stream().mapToObj(String::valueOf))
            .forEach(value -> addCheck(constraints, columnName, tableName, ">=", value));
        getConstraintAnnotations(annotationMetadata, JAKARTA_MAX, JAVAX_MAX).stream()
            .flatMap(annotation -> annotation.longValue(VALUE_MEMBER).stream().mapToObj(String::valueOf))
            .forEach(value -> addCheck(constraints, columnName, tableName, "<=", value));
        getConstraintAnnotations(annotationMetadata, JAKARTA_DECIMAL_MIN, JAVAX_DECIMAL_MIN)
            .forEach(annotation -> addCheck(constraints, columnName, tableName, annotation.booleanValue("inclusive").orElse(true) ? ">=" : ">",
                annotation.stringValue(VALUE_MEMBER).orElse("0")));
        getConstraintAnnotations(annotationMetadata, JAKARTA_DECIMAL_MAX, JAVAX_DECIMAL_MAX)
            .forEach(annotation -> addCheck(constraints, columnName, tableName, annotation.booleanValue("inclusive").orElse(true) ? "<=" : "<",
                annotation.stringValue(VALUE_MEMBER).orElse("0")));
        return constraints;
    }

    private static boolean hasConstraint(AnnotationMetadata annotationMetadata, String jakartaName, String javaxName) {
        return !getConstraintAnnotations(annotationMetadata, jakartaName, javaxName).isEmpty();
    }

    private static List<AnnotationValue<Annotation>> getConstraintAnnotations(AnnotationMetadata annotationMetadata,
                                                                                String jakartaName,
                                                                                String javaxName) {
        List<AnnotationValue<Annotation>> annotations = new ArrayList<>();
        addConstraintAnnotations(annotations, annotationMetadata, jakartaName);
        addConstraintAnnotations(annotations, annotationMetadata, javaxName);
        return annotations;
    }

    private static void addConstraintAnnotations(List<AnnotationValue<Annotation>> annotations,
                                                 AnnotationMetadata annotationMetadata,
                                                 String annotationName) {
        annotationMetadata.findAnnotation(annotationName).ifPresent(annotations::add);
        annotationMetadata.findAnnotation(annotationName + LIST_ANNOTATION_SUFFIX)
            .ifPresent(container -> annotations.addAll(container.getAnnotations(VALUE_MEMBER)));
    }

    private static void addCheck(List<SqlCheckConstraint> constraints, String columnName, String tableName, String operator, String value) {
        SqlCheckConstraint constraint = new SqlCheckConstraint(
            constraintName(columnName, tableName, operator, value),
            operator,
            value
        );
        if (!constraints.contains(constraint)) {
            constraints.add(constraint);
        }
    }

    private static String constraintName(String columnName, String tableName, String operator, String value) {
        String sanitizedValue;
        if (value.startsWith("-")) {
            sanitizedValue = "NEG_" + sanitize(value.substring(1));
        } else if (value.startsWith("+")) {
            sanitizedValue = "POS_" + sanitize(value.substring(1));
        } else {
            sanitizedValue = sanitize(value);
        }
        String name = "CK_" + sanitize(tableName) + "_" + sanitize(columnName) + "_" + opToken(operator) + "_" + sanitizedValue;
        if (name.length() <= MAX_CONSTRAINT_NAME_LENGTH) {
            return name;
        }
        String hash = constraintNameHash(name);
        return name.substring(0, MAX_CONSTRAINT_NAME_LENGTH - hash.length() - 1) + "_" + hash;
    }

    private static String constraintNameHash(String name) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8));
            StringBuilder hash = new StringBuilder(CONSTRAINT_NAME_HASH_LENGTH);
            for (byte value : digest) {
                hash.append(String.format("%02x", value & 0xff));
                if (hash.length() >= CONSTRAINT_NAME_HASH_LENGTH) {
                    return hash.substring(0, CONSTRAINT_NAME_HASH_LENGTH);
                }
            }
            throw new IllegalStateException("SHA-256 digest is shorter than expected");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static String sanitize(String value) {
        String sanitized = value.toUpperCase(java.util.Locale.ENGLISH).replaceAll("[^A-Z0-9]", "_");
        sanitized = sanitized.replaceAll("_+", "_");
        if (sanitized.startsWith("_")) {
            sanitized = sanitized.substring(1);
        }
        if (sanitized.endsWith("_")) {
            sanitized = sanitized.substring(0, sanitized.length() - 1);
        }
        return sanitized.isEmpty() ? "X" : sanitized;
    }

    private static String opToken(String operator) {
        return switch (operator) {
            case ">" -> "GT";
            case ">=" -> "GE";
            case "<" -> "LT";
            case "<=" -> "LE";
            default -> "OP";
        };
    }

    /**
     * Returns the database type corresponding to the given persistent property.
     *
     * @param property the persistent property
     * @return the database type
     * @throws IllegalStateException if the property is an association
     * @throws MappingException if the data type of the property is unknown
     */
    private static SqlDbType getDbType(PersistentProperty property, @Nullable String definition) {
        DataType dataType = property.getDataType();

        return switch (dataType) {
            case STRING -> SqlDbType.VARCHAR;
            case UUID -> SqlDbType.UUID;
            case BOOLEAN -> SqlDbType.BOOLEAN;
            case TIMESTAMP -> SqlDbType.TIMESTAMP;
            case DATE -> SqlDbType.DATE;
            case TIME -> SqlDbType.TIME;
            case LONG -> SqlDbType.BIGINT;
            case CHARACTER -> SqlDbType.CHAR;
            case INTEGER -> SqlDbType.INTEGER;
            case BIGDECIMAL -> SqlDbType.NUMERIC;
            case FLOAT -> SqlDbType.FLOAT;
            case BYTE_ARRAY -> SqlDbType.BINARY;
            case DOUBLE -> SqlDbType.DOUBLE;
            case SHORT, BYTE -> SqlDbType.SMALLINT;
            case JSON -> SqlDbType.JSON;
            case DURATION -> SqlDbType.DURATION;
            case PERIOD -> SqlDbType.PERIOD;
            case STRING_ARRAY, CHARACTER_ARRAY, SHORT_ARRAY, INTEGER_ARRAY,
                LONG_ARRAY, FLOAT_ARRAY, DOUBLE_ARRAY, BOOLEAN_ARRAY, UUID_ARRAY -> SqlDbType.ARRAY;
            default -> {
                if (property.isEnum()) {
                    yield SqlDbType.ENUM;
                } else if (property.isAssignable(Clob.class)) {
                    yield SqlDbType.CLOB;
                } else if (property.isAssignable(Blob.class)) {
                    yield SqlDbType.BLOB;
                } else if (definition != null && !definition.isEmpty()) {
                    yield SqlDbType.JAVA_OBJECT;
                } else {
                    throw new MappingException("Unable to create table column for property [" + property.getName() + "] of entity [" + property.getOwner().getName() + "] with unknown data type: " + dataType);
                }
            }
        };
    }

    /**
     * Determines whether a property is required based on its associations and own requirements.
     *
     * This method checks the associations of the given property and returns false if any of them are not required.
     * If there are no associations or all associations are required, it then checks the requirement status of the property itself.
     * If a foreign association exists, its requirement status takes precedence over the property's own requirement status.
     *
     * @param associations the associations of the property
     * @param property the property to check
     * @return true if the property is required, false otherwise
     */
    private static boolean isRequired(List<Association> associations, PersistentProperty property) {
        Association foreignAssociation = null;
        for (Association association : associations) {
            if (!association.isRequired()) {
                return false;
            }
            if (association.getKind() != Relation.Kind.EMBEDDED && foreignAssociation == null) {
                foreignAssociation = association;
            }
        }
        if (foreignAssociation != null) {
            return foreignAssociation.isRequired();
        }
        return property.isRequired();
    }

    private static List<SqlSequenceMapping> getSqlSequenceMappings(List<PersistentProperty> identities,
                                                                   NamingStrategy namingStrategy) {
        List<SqlSequenceMapping> sequences = new ArrayList<>();
        for (PersistentProperty identity : identities) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), identity, (associations, property) -> {
                if (!property.isGenerated()) {
                    return;
                }
                GeneratedValue.Type idGeneratorType = property.getAnnotationMetadata()
                    .enumValue(GeneratedValue.class, GeneratedValue.Type.class)
                    .orElse(null);
                String generatedDefinition = property.getAnnotationMetadata().stringValue(GeneratedValue.class, "definition").orElse(null);
                String definedSequenceName = property.getAnnotationMetadata().stringValue(GeneratedValue.class, "ref").orElse(null);
                String columnName = namingStrategy.mappedName(associations, property);
                sequences.add(new SqlSequenceMapping(columnName, generatedDefinition, definedSequenceName, property.getDataType(), Optional.ofNullable(idGeneratorType)));
            });
        }
        return sequences;
    }

    private static List<String> getAuxiliaryStatements(PersistentEntity entity, String tableName, NamingStrategy namingStrategy, Dialect dialect) {
        if (dialect != Dialect.ORACLE) {
            return List.of();
        }
        List<String> statements = new ArrayList<>();
        for (PersistentProperty property : entity.getPersistentProperties()) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), property, (associations, persistentProperty) -> {
                if (persistentProperty.isAssignable(Geometry.class)) {
                    int srid = 0;
                    AnnotationMetadata annotationMetadata = persistentProperty.getAnnotationMetadata();
                    OptionalInt sridOpt = annotationMetadata.intValue(Srid.class);
                    if (sridOpt.isPresent()) {
                        srid = sridOpt.getAsInt();
                    } else if (annotationMetadata.hasAnnotation(Index.class)) {
                        srid = Srid.WGS_84;
                    }
                    String columnName = namingStrategy.mappedName(associations, persistentProperty);
                    if (srid == Srid.WGS_84 || srid == Srid.ETRS_89) {
                        statements.add(ORACLE_GEOM_METADATA_STATEMENT.formatted(tableName, columnName, "-180", "180", "0.005", "-90", "90", "0.005", srid));
                    } else if (srid == Srid.WEB_MERCATOR) {
                        statements.add(ORACLE_GEOM_METADATA_STATEMENT.formatted(tableName, columnName, "-20037508.3427892", "20037508.3427892", "0.001", "-20037508.3427892", "20037508.3427892", "0.001", srid));
                    }
                }
            });
        }
        return statements;
    }

    private static List<SqlIndexMapping> getSqlIndexMappings(PersistentEntity entity,
                                                             Dialect dialect,
                                                             List<SqlIndexDefinitionProvider> sqlIndexDefinitionProviders) {
        NamingStrategy namingStrategy = entity.getNamingStrategy();
        Set<SqlIndexMapping> indexMappings = new LinkedHashSet<>();
        addSqlIndexMappings(entity, namingStrategy, Collections.emptyList(), indexMappings, dialect, sqlIndexDefinitionProviders);
        return new ArrayList<>(indexMappings);
    }

    /**
     * Returns the JPA unique constraints of the entity table as unique indexes: the {@code @Column(unique = true)} columns
     * (including the columns of embedded values and of a composite identity), the {@code @JoinColumn(unique = true)} join columns of the to-one associations
     * and {@code @Table(uniqueConstraints = @UniqueConstraint(...))}.
     *
     * <p>The unique constraints are optional indexes, created only when enabled, and a database can reject an index
     * on an already indexed column list (Oracle ORA-01408). A unique constraint is therefore kept only when no other
     * index of the table covers its column set (in any order):
     * <ul>
     *     <li>the declared primary key (see {@link #isPrimaryKeyDeclared(List, Dialect)}),</li>
     *     <li>a declared unique plain {@code @Index}, which already enforces the uniqueness,</li>
     *     <li>another unique constraint, see {@link #deduplicateUniqueConstraints(Collection, Set)}.</li>
     * </ul>
     * A unique constraint on exactly the column list of a declared non unique {@code @Index} is kept, when the unique
     * constraints are enabled the two are merged by {@link #withUniqueConstraintIndexes(SqlTableMapping)}.
     *
     * @param entity The entity
     * @param primaryKeyColumns The primary key columns declared by the table, empty when the table has no primary key
     * @param tableColumns The table columns
     * @param indexes The declared indexes of the table
     * @return The unique constraints
     */
    private static List<SqlIndexMapping> getSqlUniqueConstraintMappings(PersistentEntity entity,
                                                                        List<String> primaryKeyColumns,
                                                                        List<String> tableColumns,
                                                                        List<SqlIndexMapping> indexes) {
        String tableName = entity.getPersistedName();
        Set<SqlIndexMapping> uniqueConstraints = new LinkedHashSet<>();
        addUniqueIdentityColumns(tableName, entity, uniqueConstraints);
        addUniqueColumns(tableName, entity, entity.getNamingStrategy(), Collections.emptyList(), uniqueConstraints);
        Set<SqlIndexMapping> namedConstraints = new HashSet<>();
        addJpaUniqueConstraints(entity, tableName, tableColumns, uniqueConstraints, namedConstraints);
        Set<Set<String>> uniqueColumnSets = new HashSet<>();
        if (!primaryKeyColumns.isEmpty()) {
            uniqueColumnSets.add(new HashSet<>(primaryKeyColumns));
        }
        for (SqlIndexMapping index : indexes) {
            if (index.unique() && isPlainIndex(index)) {
                uniqueColumnSets.add(uniqueColumnSet(index));
            }
        }
        return deduplicateUniqueConstraints(uniqueConstraints, namedConstraints).stream()
            .filter(uniqueConstraint -> !uniqueColumnSets.contains(uniqueColumnSet(uniqueConstraint)))
            .toList();
    }

    /**
     * Returns the table mapping as it is created and validated with the unique constraints enabled: a unique constraint
     * on exactly the column list (in the same order) of a declared non unique plain index makes that index unique,
     * with its declared name, instead of creating a second index on the same columns, which some databases reject
     * (Oracle ORA-01408). Without the unique constraints the declared index stays non unique.
     *
     * @param table The table mapping
     * @return The table mapping with the merged indexes and the remaining unique constraints
     * @since 5.3.0
     */
    @Internal
    public static SqlTableMapping withUniqueConstraintIndexes(SqlTableMapping table) {
        if (table.uniqueConstraints().isEmpty() || table.indexes().isEmpty()) {
            return table;
        }
        List<SqlIndexMapping> indexes = new ArrayList<>(table.indexes());
        List<SqlIndexMapping> uniqueConstraints = new ArrayList<>();
        for (SqlIndexMapping uniqueConstraint : table.uniqueConstraints()) {
            int indexPosition = indexOfNonUniquePlainIndex(indexes, uniqueConstraint.columns());
            if (indexPosition < 0) {
                uniqueConstraints.add(uniqueConstraint);
            } else {
                SqlIndexMapping index = indexes.get(indexPosition);
                indexes.set(indexPosition, new SqlIndexMapping(index.name(), true, index.columns()));
            }
        }
        if (uniqueConstraints.size() == table.uniqueConstraints().size()) {
            return table;
        }
        return new SqlTableMapping(table.schema(), table.name(), table.escape(), table.type(), table.primaryKeyColumns(), table.columns(),
            table.sequences(), indexes, table.auxiliaryStatements(), uniqueConstraints, table.distribution());
    }

    /**
     * Returns the table mapping as it is validated with the unique constraints enabled: the declared indexes and the
     * unique constraints are validated apart, so a schema can satisfy each with its own index, but a unique constraint
     * merged into a declared index by {@link #withUniqueConstraintIndexes(SqlTableMapping)} takes the name of that
     * index, since the creation discards its own name (which isn't resolved, it can be a placeholder without a value).
     * The other unique constraints whose names the creation discards (duplicated, on the primary key or on a declared
     * unique index) are not part of the mapping.
     *
     * @param table The table mapping
     * @return The table mapping to validate
     * @since 5.3.0
     */
    @Internal
    public static SqlTableMapping withMergedUniqueConstraintNames(SqlTableMapping table) {
        if (table.uniqueConstraints().isEmpty() || table.indexes().isEmpty()) {
            return table;
        }
        List<SqlIndexMapping> uniqueConstraints = new ArrayList<>();
        boolean renamed = false;
        for (SqlIndexMapping uniqueConstraint : table.uniqueConstraints()) {
            int indexPosition = indexOfNonUniquePlainIndex(table.indexes(), uniqueConstraint.columns());
            if (indexPosition < 0) {
                uniqueConstraints.add(uniqueConstraint);
            } else {
                String indexName = resolveIndexName(table.name(), table.indexes().get(indexPosition));
                uniqueConstraints.add(new SqlIndexMapping(indexName, true, uniqueConstraint.columns()));
                renamed = true;
            }
        }
        if (!renamed) {
            return table;
        }
        return new SqlTableMapping(table.schema(), table.name(), table.escape(), table.type(), table.primaryKeyColumns(), table.columns(),
            table.sequences(), table.indexes(), table.auxiliaryStatements(), uniqueConstraints, table.distribution());
    }

    /**
     * Checks that every unique index of a sharded table, the declared ones and the unique constraints, contains the
     * sharding key columns, like the declared unique indexes are checked by the mapping of a sharded entity: a unique
     * index without them can't be local to a shard (Oracle rejects it). The unique constraints are checked only when
     * they are created, after a declared index on their columns has been made unique by
     * {@link #withUniqueConstraintIndexes(SqlTableMapping)}.
     *
     * @param table The table mapping with the indexes that are created
     * @throws MappingException if a unique index doesn't contain the sharding key columns
     * @since 5.3.0
     */
    @Internal
    public static void checkShardedUniqueIndexes(SqlTableMapping table) {
        SqlTableDistribution distribution = table.distribution();
        if (distribution == null || distribution.type() != SqlTableDistribution.Type.SHARDED) {
            return;
        }
        List<String> keyColumns = distribution.keyColumns();
        Stream.concat(table.indexes().stream(), table.uniqueConstraints().stream())
            .filter(index -> index.unique() && !containsColumns(index.columns(), keyColumns))
            .findFirst()
            .ifPresent(index -> {
                throw new MappingException("The unique index on " + Arrays.toString(index.columns()) + " of sharded table [" + table.name()
                    + "] must contain the sharding key columns " + keyColumns);
            });
    }

    private static int indexOfNonUniquePlainIndex(List<SqlIndexMapping> indexes, String[] columns) {
        for (int i = 0; i < indexes.size(); i++) {
            SqlIndexMapping index = indexes.get(i);
            if (!index.unique() && isPlainIndex(index) && Arrays.equals(index.columns(), columns)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * @return Whether the index is a plain index on its columns, not a vector, spatial or provider defined index
     */
    private static boolean isPlainIndex(SqlIndexMapping index) {
        return index.sqlIndexDefinitionProvider() == null && index.vectorIndexMetadata() == null && !index.spatial();
    }

    /**
     * Keeps a single unique constraint for each set of columns, regardless of the column order, since a database
     * can reject a second index on the same columns (Oracle ORA-01408). An explicitly named constraint
     * ({@code @UniqueConstraint(name = ...)}) replaces a constraint with a generated name, among explicitly named
     * constraints the first declared one is kept.
     *
     * @param uniqueConstraints The unique constraints in the declaration order
     * @param namedConstraints The explicitly named constraints
     * @return The deduplicated unique constraints, in the order of the first constraint of each column set
     */
    private static Collection<SqlIndexMapping> deduplicateUniqueConstraints(Collection<SqlIndexMapping> uniqueConstraints,
                                                                            Set<SqlIndexMapping> namedConstraints) {
        Map<Set<String>, SqlIndexMapping> byColumns = new LinkedHashMap<>();
        for (SqlIndexMapping uniqueConstraint : uniqueConstraints) {
            byColumns.merge(uniqueColumnSet(uniqueConstraint), uniqueConstraint, (existing, duplicate) ->
                !namedConstraints.contains(existing) && namedConstraints.contains(duplicate) ? duplicate : existing);
        }
        return byColumns.values();
    }

    private static Set<String> uniqueColumnSet(SqlIndexMapping uniqueConstraint) {
        return new HashSet<>(Arrays.asList(uniqueConstraint.columns()));
    }

    /**
     * Whether the created table declares a primary key on the primary key columns. MySQL can't declare the primary key
     * on a single not generated byte array column, a BLOB without a length, the table is created without a primary key.
     * A generated identity column declares the primary key in its column definition.
     *
     * @param primaryKeyColumns The primary key columns
     * @param dialect The dialect
     * @return true if the created table has a primary key
     */
    static boolean isPrimaryKeyDeclared(List<SqlColumnMapping> primaryKeyColumns, Dialect dialect) {
        if (primaryKeyColumns.isEmpty()) {
            return false;
        }
        if (primaryKeyColumns.size() > 1) {
            return true;
        }
        SqlColumnMapping primaryKeyColumn = primaryKeyColumns.getFirst();
        return primaryKeyColumn.isAutoGenerated()
            || dialect != Dialect.MYSQL
            || primaryKeyColumn.getDataType() != DataType.BYTE_ARRAY;
    }

    /**
     * Adds the unique columns of a composite identity: the {@code @Column(unique = true)} components of an
     * {@code @EmbeddedId} or of an {@code @IdClass} identity, which aren't part of the persistent properties.
     * A unique scalar identity column is collected too, the caller skips a constraint on all the primary key columns
     * when the table declares the primary key (MySQL creates a table with a byte array identity without one).
     */
    private static void addUniqueIdentityColumns(String tableName, PersistentEntity entity, Set<SqlIndexMapping> uniqueConstraints) {
        List<PersistentProperty> identities = entity.getIdentityProperties();
        NamingStrategy namingStrategy = entity.getNamingStrategy();
        for (PersistentProperty identity : identities) {
            if (identity instanceof Association association) {
                if (association.getKind() == Relation.Kind.EMBEDDED) {
                    addUniqueColumns(tableName, association.getAssociatedEntity(), namingStrategy, List.of(association), uniqueConstraints);
                }
            } else if (SqlQueryBuilderUtils.isUniqueColumn(identity.getAnnotationMetadata())) {
                String columnName = namingStrategy.mappedName(Collections.emptyList(), identity);
                uniqueConstraints.add(new SqlIndexMapping(uniqueConstraintName(tableName, List.of(columnName)), true, new String[]{columnName}));
            }
        }
    }

    private static void addUniqueColumns(String tableName,
                                         PersistentEntity entity,
                                         NamingStrategy namingStrategy,
                                         List<Association> associations,
                                         Set<SqlIndexMapping> uniqueConstraints) {
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property instanceof Association association) {
                if (association.getKind() == Relation.Kind.EMBEDDED) {
                    List<Association> newAssociations = new ArrayList<>(associations);
                    newAssociations.add(association);
                    addUniqueColumns(tableName, association.getAssociatedEntity(), namingStrategy, newAssociations, uniqueConstraints);
                } else if (!association.isForeignKey()) {
                    addUniqueJoinColumns(tableName, association, namingStrategy, associations, uniqueConstraints);
                }
            } else if (SqlQueryBuilderUtils.isUniqueColumn(property.getAnnotationMetadata())) {
                String columnName = namingStrategy.mappedName(associations, property);
                uniqueConstraints.add(new SqlIndexMapping(uniqueConstraintName(tableName, List.of(columnName)), true, new String[]{columnName}));
            }
        }
    }

    /**
     * Adds a single column unique constraint for every {@code @JoinColumn(unique = true)} of the to-one association, also for
     * a join column of a composite join ({@code @JoinColumns}), since the annotation declares the uniqueness of its own column.
     * The uniqueness of the combined join columns is declared with {@code @Table(uniqueConstraints = ...)}.
     * The annotated join column is matched to the table column stored by the association by its name, an unnamed one
     * only when the association has a single join column.
     */
    private static void addUniqueJoinColumns(String tableName,
                                             Association association,
                                             NamingStrategy namingStrategy,
                                             List<Association> associations,
                                             Set<SqlIndexMapping> uniqueConstraints) {
        List<String> uniqueJoinColumns = SqlQueryBuilderUtils.getUniqueJoinColumnNames(association.getAnnotationMetadata());
        if (uniqueJoinColumns.isEmpty()) {
            return;
        }
        List<String> joinColumns = new ArrayList<>();
        PersistentEntityUtils.traversePersistentProperties(associations, association,
            (joinAssociations, joinProperty) -> joinColumns.add(namingStrategy.mappedName(joinAssociations, joinProperty)));
        for (String declaredColumn : uniqueJoinColumns) {
            String column = resolveJoinColumn(joinColumns, declaredColumn);
            if (column != null) {
                uniqueConstraints.add(new SqlIndexMapping(uniqueConstraintName(tableName, List.of(column)), true, new String[]{column}));
            } else if (LOG.isDebugEnabled()) {
                LOG.debug("Unique join column [{}] of association [{}] doesn't match a single join column {}, it is not created",
                    declaredColumn, association.getName(), joinColumns);
            }
        }
    }

    /**
     * @return The join column matching the declared join column name, exactly or else a single one ignoring the case,
     * the only join column for an unnamed one, or null
     */
    private static @Nullable String resolveJoinColumn(List<String> joinColumns, String declaredColumn) {
        String name = unquote(declaredColumn.trim());
        if (name.isEmpty()) {
            return joinColumns.size() == 1 ? joinColumns.getFirst() : null;
        }
        if (joinColumns.contains(name)) {
            return name;
        }
        List<String> matchingColumns = joinColumns.stream().filter(column -> column.equalsIgnoreCase(name)).distinct().toList();
        return matchingColumns.size() == 1 ? matchingColumns.getFirst() : null;
    }

    /**
     * Resolves the name of the index: the declared name, or the name generated by the schema generation
     * ({@code idx_} followed by the table and column names) for an unnamed index.
     *
     * @param tableName The (unescaped) table name
     * @param indexMapping The index mapping
     * @return The index name
     * @since 5.3.0
     */
    public static String resolveIndexName(String tableName, SqlIndexMapping indexMapping) {
        if (StringUtils.isNotEmpty(indexMapping.name())) {
            return indexMapping.name();
        }
        String columns = Arrays.stream(prepareIndexNamePart(String.join(", ", indexMapping.columns())).split(","))
            .map(column -> "_" + column)
            .collect(Collectors.joining());
        return "idx_" + prepareIndexNamePart(tableName) + columns;
    }

    private static String prepareIndexNamePart(String value) {
        return value.chars()
            .mapToObj(c -> String.valueOf((char) c))
            .filter(x -> !x.equals(" "))
            .filter(x -> !x.equals("\""))
            .map(String::toLowerCase)
            .collect(Collectors.joining());
    }

    /**
     * Resolves the table column of a unique constraint column name, the name can be quoted. The column with the exact name
     * is preferred, since a database with case-sensitive names can have columns differing only by the case, then a single
     * column matching the name case-insensitively, then the column of the property with the name (like the Hibernate logical
     * column names). The mappings are resolved regardless of whether the unique constraints are generated,
     * so an unresolved name doesn't fail, it is kept as declared.
     */
    private static String resolveUniqueConstraintColumn(PersistentEntity entity, List<String> tableColumns, String declaredColumn) {
        String name = unquote(declaredColumn.trim());
        if (tableColumns.contains(name)) {
            return name;
        }
        List<String> matchingColumns = tableColumns.stream().filter(column -> column.equalsIgnoreCase(name)).distinct().toList();
        if (matchingColumns.size() == 1) {
            return matchingColumns.getFirst();
        }
        if (matchingColumns.isEmpty()) {
            PersistentPropertyPath propertyPath = entity.getPropertyPath(name);
            if (propertyPath != null && !(propertyPath.getProperty() instanceof Association)) {
                String column = entity.getNamingStrategy().mappedName(propertyPath.getAssociations(), propertyPath.getProperty());
                if (tableColumns.contains(column)) {
                    return column;
                }
            }
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("Unique constraint column [{}] of entity [{}] doesn't match a single table column {}, using it as declared",
                declaredColumn, entity.getName(), matchingColumns.isEmpty() ? tableColumns : matchingColumns);
        }
        return name;
    }

    private static String unquote(String name) {
        if (name.length() > 1) {
            char first = name.charAt(0);
            char last = name.charAt(name.length() - 1);
            if ((first == '"' && last == '"') || (first == '`' && last == '`') || (first == '[' && last == ']')) {
                return name.substring(1, name.length() - 1);
            }
        }
        return name;
    }

    /**
     * Adds unique indexes for JPA {@code @Table(uniqueConstraints = @UniqueConstraint(...))}. The constraint declares
     * physical column names, which can be any table column, including embedded and association columns.
     * An unnamed constraint gets a bounded name, see {@link #uniqueConstraintName(String, List)}.
     */
    private static void addJpaUniqueConstraints(PersistentEntity entity,
                                                String tableName,
                                                List<String> tableColumns,
                                                Set<SqlIndexMapping> indexMappings,
                                                Set<SqlIndexMapping> namedIndexMappings) {
        for (String tableAnnotation : JPA_TABLE_ANNOTATIONS) {
            AnnotationValue<Annotation> table = entity.getAnnotationMetadata().getAnnotation(tableAnnotation);
            if (table == null) {
                continue;
            }
            for (AnnotationValue<Annotation> uniqueConstraint : table.getAnnotations("uniqueConstraints")) {
                String[] declaredColumns = uniqueConstraint.stringValues("columnNames");
                if (declaredColumns.length == 0) {
                    continue;
                }
                List<String> columns = Arrays.stream(declaredColumns)
                    .map(declaredColumn -> resolveUniqueConstraintColumn(entity, tableColumns, declaredColumn))
                    .toList();
                String declaredName = uniqueConstraint.stringValue("name").filter(StringUtils::isNotEmpty).orElse(null);
                String name = declaredName != null ? declaredName : uniqueConstraintName(tableName, columns);
                SqlIndexMapping indexMapping = new SqlIndexMapping(name, true, columns.toArray(new String[0]));
                indexMappings.add(indexMapping);
                if (declaredName != null) {
                    namedIndexMappings.add(indexMapping);
                }
            }
        }
    }

    @SuppressWarnings("java:S3776")
    private static void addSqlIndexMappings(PersistentEntity entity,
                                            NamingStrategy namingStrategy,
                                            List<Association> associations,
                                            Set<SqlIndexMapping> indexMappings,
                                            Dialect dialect,
                                            List<SqlIndexDefinitionProvider> sqlIndexDefinitionProviders) {
        Map<String, PersistentPropertyPath> propertyMap = new LinkedHashMap<>();
        // A unique index of a sharded table has to contain the sharding key, which is part of the primary key
        List<PersistentProperty> indexableProperties = new ArrayList<>(entity.getIdentityProperties());
        indexableProperties.addAll(entity.getPersistentProperties());
        for (PersistentProperty property : indexableProperties) {
            if (property instanceof Association association && association.isForeignKey()) {
                continue;
            }
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), property, (propertyAssociations, leaf) -> {
                String columnName = namingStrategy.mappedName(propertyAssociations, leaf);
                propertyMap.put(columnName, PersistentPropertyPath.of(propertyAssociations, leaf, ""));
            });
        }

        final Optional<List<AnnotationValue<Index>>> indexes = entity
            .findAnnotation(Indexes.class)
            .map(idxes -> idxes.getAnnotations(VALUE_MEMBER, Index.class));

        Stream.of(indexes)
            .flatMap(Optional::stream)
            .flatMap(Collection::stream)
            .map(index -> toSqlIndexMapping(index, propertyMap, namingStrategy, associations))
            .forEach(indexMappings::add);

        for (PersistentProperty prop : entity.getPersistentProperties()) {
            AnnotationValue<VectorIndex> vi = prop.getAnnotationMetadata().getAnnotation(VectorIndex.class);
            if (vi != null) {
                String name = vi.stringValue("name").orElse("");
                VectorIndexType indexType = vi.enumValue("vectorIndexType", VectorIndexType.class).orElse(VectorIndexType.IVF);
                VectorIndexType.DistanceType distanceType = vectorIndexDistanceType(vi, prop);
                int accuracy = vi.intValue("accuracy").orElse(90);
                boolean sparse = VectorShape.isSparse(prop.getAnnotationMetadata());
                String columnName = namingStrategy.mappedName(associations, prop);
                VectorIndexMetadata meta = new VectorIndexMetadata(indexType, distanceType, accuracy, sparse, prop.isAssignable(BinaryVector.class));
                SqlIndexDefinitionProvider provider = null;
                io.micronaut.core.type.Argument<?> arg;
                if (prop instanceof io.micronaut.data.model.runtime.RuntimePersistentProperty<?> rpp) {
                    arg = rpp.getArgument();
                } else {
                    arg = io.micronaut.core.type.Argument.of(Object.class);
                }
                for (SqlIndexDefinitionProvider sqlIndexDefinitionProvider: sqlIndexDefinitionProviders) {
                    try {
                        if (sqlIndexDefinitionProvider.supports(arg, dialect)) {
                            provider = sqlIndexDefinitionProvider;
                            break;
                        }
                    } catch (Exception e) {
                        if (LOG.isDebugEnabled()) {
                            LOG.debug("Ignoring SqlIndexDefinitionProvider [{}] failure while resolving index for property [{}]",
                                sqlIndexDefinitionProvider.getClass().getName(), prop.getName(), e);
                        }
                    }
                }
                if (provider == null) {
                    throw new MappingException("Vector indexes are not supported for dialect " + dialect + " on property: " + prop.getName());
                }
                indexMappings.add(new SqlIndexMapping(name, false, new String[]{columnName}, provider, meta, false));
            }
        }

        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property instanceof Association association && association.getKind() == Relation.Kind.EMBEDDED) {
                PersistentEntity embeddedEntity = association.getAssociatedEntity();
                List<Association> newAssociations = new ArrayList<>(associations);
                newAssociations.add(association);
                addSqlIndexMappings(embeddedEntity, namingStrategy, newAssociations, indexMappings, dialect, sqlIndexDefinitionProviders);
            }
        }
    }

    private static SqlIndexMapping toSqlIndexMapping(AnnotationValue<Index> index,
                                                     Map<String, PersistentPropertyPath> propertyMap,
                                                     NamingStrategy namingStrategy,
                                                     List<Association> associations) {
        String name = index.stringValue("name").orElse("");
        boolean unique = index.booleanValue("unique").orElse(false);
        String[] declaredColumns = index.stringValues("columns");
        boolean spatial = false;
        Integer spatialSrid = null;
        String[] mappedColumns = new String[declaredColumns.length];
        for (int i = 0; i < declaredColumns.length; i++) {
            String declaredColumn = declaredColumns[i];
            PersistentPropertyPath propertyPath = propertyMap.get(declaredColumn);
            if (propertyPath == null) {
                throw new MappingException("Persistent property not found for column: " + declaredColumn);
            }
            PersistentProperty persistentProperty = propertyPath.getProperty();
            if (persistentProperty.isAssignable(Geometry.class)) {
                OptionalInt optSrid = persistentProperty.getAnnotationMetadata().intValue(Srid.class);
                if (optSrid.isPresent()) {
                    spatialSrid = optSrid.getAsInt();
                }
                spatial = true;
            }
            List<Association> propertyAssociations = new ArrayList<>(associations);
            propertyAssociations.addAll(propertyPath.getAssociations());
            mappedColumns[i] = namingStrategy.mappedName(propertyAssociations, persistentProperty);
        }
        if (spatial && mappedColumns.length > 1) {
            throw new MappingException("A geospatial column cannot be included in a composite index. Index columns: " + Arrays.toString(mappedColumns));
        }
        return new SqlIndexMapping(name, unique, mappedColumns, spatial, spatialSrid);
    }

    private static List<SqlColumnMapping> getPrimaryKeyColumns(List<SqlColumnDefinitionProvider> columnDefinitionProviders,
                                                               List<PersistentProperty> identities,
                                                               NamingStrategy namingStrategy,
                                                               String tableName,
                                                               Dialect dialect) {
        List<SqlColumnMapping> primaryKeyColumns = new ArrayList<>(identities.size());
        for (PersistentProperty identity : identities) {
            List<PersistentPropertyPath> ids = new ArrayList<>();
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), identity, (associations, property)
                -> ids.add(PersistentPropertyPath.of(associations, property, "")));
            for (PersistentPropertyPath pp : ids) {
                String columnName = namingStrategy.mappedName(pp.getAssociations(), pp.getProperty());
                SqlColumnMapping column = getColumnDefinition(columnDefinitionProviders, pp.getProperty(), columnName, tableName, true,
                    isRequired(pp.getAssociations(), pp.getProperty()), !SqlQueryBuilderUtils.isNotForeign(pp.getAssociations()), dialect);
                primaryKeyColumns.add(column);
            }
        }
        return primaryKeyColumns;
    }

    /**
     * Returns the Oracle JSON relational duality view mapping of the {@link JsonView} entity: the view name and the tree
     * of its tables, each with its JSON key, relationship, allowed operations and JSON fields. The tree, JSON keys and columns
     * are resolved the same way as when the view is created, see {@link SqlQueryBuilder#buildCreateTableStatements(PersistentEntity)}.
     *
     * @param viewEntity The {@link JsonView} entity
     * @return The view mapping or null if the entity is not a JSON view
     * @since 5.3.0
     */
    public static @Nullable SqlJsonViewMapping getSqlJsonViewMapping(PersistentEntity viewEntity) {
        // Built by the query builder creating the view, so that the mapping follows the created view
        return new SqlQueryBuilder(Dialect.ORACLE).buildJsonViewMapping(viewEntity);
    }

    /**
     * Resolves the JSON keys and the columns of the fields of an embedded id in a JSON view.
     * <p>
     * The primary key columns of the entity table are those of all its identity properties (an embedded id or several
     * {@code @Id} properties), each keyed by its property path, like {@code user.id} for the id of the association
     * {@code user} of an embedded id, and named like the primary key columns are named when the table is created.
     * Each persistent property of the view embedded id is matched by its property path. A scalar view field, like
     * {@code Long supplier}, matches the single column of the association of the entity with the same name, like
     * {@code supplier.id}. Its JSON key is its name, or its whole path when it is stored in more columns (an embedded or
     * an association with a composite id).
     *
     * @param entity The entity of the view table
     * @param identity The embedded id property of the view
     * @return The column names by the JSON keys, in the order of the persistent properties
     * @since 5.3.0
     */
    public static Map<String, String> jsonViewEmbeddedIdColumns(PersistentEntity entity, PersistentProperty identity) {
        Map<String, String> primaryKeyColumns = new LinkedHashMap<>();
        NamingStrategy namingStrategy = entity.getNamingStrategy();
        for (PersistentProperty entityIdentity : entity.getIdentityProperties()) {
            PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), entityIdentity, (associations, property) ->
                primaryKeyColumns.put(identityPath(entityIdentity, associations, property), namingStrategy.mappedName(associations, property)));
        }
        // The property paths of the view embedded id grouped by its persistent properties
        Map<String, List<String>> pathsByProperty = new LinkedHashMap<>();
        PersistentEntityUtils.traversePersistentProperties(Collections.emptyList(), identity, (associations, property) -> {
            String path = identityPath(identity, associations, property);
            pathsByProperty.computeIfAbsent(path.split("\\.", 2)[0], name -> new ArrayList<>()).add(path);
        });
        Map<String, String> columns = new LinkedHashMap<>();
        pathsByProperty.forEach((name, paths) -> {
            for (String path : paths) {
                String column = primaryKeyColumn(primaryKeyColumns, path);
                if (column == null) {
                    throw new IllegalStateException("Embedded id field [" + path + "] of JSON view " + identity.getOwner().getName()
                        + " is not a primary key property of entity " + entity.getName());
                }
                columns.put(paths.size() == 1 ? name : path, column);
            }
        });
        return columns;
    }

    /**
     * @return The primary key column of the property path, or the single column of the association at that path
     */
    private static @Nullable String primaryKeyColumn(Map<String, String> primaryKeyColumns, String path) {
        String column = primaryKeyColumns.get(path);
        if (column != null) {
            return column;
        }
        String associationPrefix = path + '.';
        List<String> associationColumns = primaryKeyColumns.entrySet().stream()
            .filter(entry -> entry.getKey().startsWith(associationPrefix))
            .map(Map.Entry::getValue)
            .toList();
        return associationColumns.size() == 1 ? associationColumns.getFirst() : null;
    }

    /**
     * @return The path of an identity column property, relative to the embedded id (its own name is not part of the path)
     */
    private static String identityPath(PersistentProperty identity, List<Association> associations, PersistentProperty property) {
        Stream<String> names = Stream.concat(associations.stream().map(PersistentProperty::getName), Stream.of(property.getName()));
        if (identity instanceof Embedded) {
            names = names.skip(1);
        }
        return names.collect(Collectors.joining("."));
    }

    /**
     * Resolves the generation strategy of the sequence mapping for the given dialect, using the dialect default
     * when no strategy is declared.
     *
     * @param sequence The sequence mapping
     * @param dialect The dialect
     * @return The effective generation type
     * @since 5.3.0
     */
    public static GeneratedValue.Type resolveGeneratedValueType(SqlSequenceMapping sequence, Dialect dialect) {
        return sequence.generatedValueType()
            .orElseGet(() -> defaultAutoStrategy(sequence.dataType(), dialect));
    }

    /**
     * Returns the default generation type used for {@link GeneratedValue.Type#AUTO}.
     *
     * @param dataType The data type of the generated property
     * @param dialect The dialect
     * @return The default generation type
     * @since 5.3.0
     */
    public static GeneratedValue.Type defaultAutoStrategy(DataType dataType, Dialect dialect) {
        if (dataType == DataType.UUID) {
            return GeneratedValue.Type.UUID;
        }
        if (dialect == Dialect.ORACLE) {
            return GeneratedValue.Type.SEQUENCE;
        }
        return AUTO;
    }

    /**
     * Whether a database sequence is expected to exist for the given sequence mapping.
     *
     * @param sequence The sequence mapping
     * @param dialect The dialect
     * @return true if schema generation creates a sequence for the mapping
     * @since 5.3.0
     */
    public static boolean requiresSequence(SqlSequenceMapping sequence, Dialect dialect) {
        if (sequence.definition() != null) {
            return StringUtils.isNotEmpty(sequence.definedName());
        }
        return resolveGeneratedValueType(sequence, dialect) == GeneratedValue.Type.SEQUENCE;
    }

    /**
     * Resolves the (unqualified and unquoted) name of the sequence.
     *
     * @param table The table mapping owning the sequence
     * @param sequence The sequence mapping
     * @param dialect The dialect
     * @return The sequence name
     * @since 5.3.0
     */
    public static String resolveSequenceName(SqlTableMapping table, SqlSequenceMapping sequence, Dialect dialect) {
        if (StringUtils.isNotEmpty(sequence.definedName())) {
            return Objects.requireNonNull(sequence.definedName());
        }
        if (sequence.definition() != null && dialect == Dialect.SQL_SERVER) {
            throw new MappingException(
                "@GeneratedValue with a custom sequence definition requires 'ref' for SQL Server column: " + sequence.columnName()
            );
        }
        return table.name() + SqlQueryBuilderUtils.SEQ_SUFFIX;
    }

    /**
     * Resolves the name of the sequence of a table: the explicit reference of {@code @GeneratedValue(ref = ...)}, or the
     * identifier derived from the table name.
     *
     * @param table The table mapping owning the sequence
     * @param sequence The sequence mapping
     * @return The sequence name
     * @since 5.3.0
     */
    public static SqlSequenceName sequenceName(SqlTableMapping table, SqlSequenceMapping sequence) {
        return SqlSequenceName.of(sequence.definedName(), table.name());
    }

    /**
     * The PostgreSQL reference to a sequence, used to create the sequence, in the {@code nextval('...')} of the inserts and
     * to validate the sequence.
     * <ul>
     *     <li>A derived sequence name is a single identifier: kept unquoted when it is a valid unquoted identifier, so that
     *     PostgreSQL folds it to lower case as the inserts always did, otherwise quoted, like the default sequence
     *     {@code "order.items_seq"} of the quoted table {@code "order.items"}. It is qualified with the schema of the table.</li>
     *     <li>An explicit reference is SQL kept as written. A qualified reference, like {@code shared.item_seq}, names its
     *     own schema, an unqualified one is qualified with the schema of the table.</li>
     * </ul>
     * The schema of the table is quoted like the schema of the table.
     * <p>
     * The quoting and the qualification are decided on the resolved names. When the schema or the sequence name contains
     * property placeholders, which are only resolved where the SQL is executed (the generated SQL of the repositories is
     * rendered at compile time), the reference is a placeholder rendering it from the resolved names, see
     * {@link PostgresSequenceReferenceExpressionResolver}: a table {@code ${table}} set to {@code Orders} has the sequence
     * {@code Orders_seq}, and a ref {@code ${sequence}} set to {@code item_seq} or to {@code shared.item_seq} is rendered
     * like the literal ref, in the schema creation, the inserts and the schema validation alike.
     *
     * @param schema The unquoted schema of the table or null
     * @param sequenceName The sequence name, see {@link #sequenceName(SqlTableMapping, SqlSequenceMapping)}
     * @param escape Whether the schema is quoted
     * @return The sequence reference
     * @since 5.3.0
     */
    public static String postgresSequenceReference(@Nullable String schema, SqlSequenceName sequenceName, boolean escape) {
        if (hasPlaceholder(schema) || hasPlaceholder(sequenceName.name())) {
            return PostgresSequenceReferenceExpressionResolver.placeholder(schema, sequenceName, escape, false);
        }
        return renderPostgresSequenceReference(schema, sequenceName, escape);
    }

    /**
     * The PostgreSQL reference to a sequence in a string literal, like {@code nextval('...')}, with its quotes doubled,
     * see {@link #postgresSequenceReference(String, SqlSequenceName, boolean)}.
     *
     * @param schema The unquoted schema of the table or null
     * @param sequenceName The sequence name
     * @param escape Whether the schema is quoted
     * @return The sequence reference for a string literal
     */
    static String postgresSequenceReferenceLiteral(@Nullable String schema, SqlSequenceName sequenceName, boolean escape) {
        if (hasPlaceholder(schema) || hasPlaceholder(sequenceName.name())) {
            return PostgresSequenceReferenceExpressionResolver.placeholder(schema, sequenceName, escape, true);
        }
        return renderPostgresSequenceReference(schema, sequenceName, escape).replace("'", "''");
    }

    /**
     * Renders the PostgreSQL reference to a sequence from resolved names.
     */
    static String renderPostgresSequenceReference(@Nullable String schema, SqlSequenceName sequenceName, boolean escape) {
        String name = sequenceName.name();
        if (sequenceName.explicitRef() && isQualifiedPostgresName(name)) {
            return name;
        }
        String identifier = sequenceName.explicitRef() ? name : postgresIdentifier(name);
        if (StringUtils.isEmpty(schema)) {
            return identifier;
        }
        return (escape ? '"' + schema + '"' : schema) + '.' + identifier;
    }

    private static boolean hasPlaceholder(@Nullable String name) {
        return name != null && name.contains(PLACEHOLDER_PREFIX);
    }

    /**
     * @return The identifier, quoted unless it is a valid unquoted identifier
     */
    private static String postgresIdentifier(String identifier) {
        if (POSTGRES_UNQUOTED_IDENTIFIER.matcher(identifier).matches()) {
            return identifier;
        }
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    /**
     * Parses the SQL name written by the user: it is qualified when it has a separator outside of the quoted identifiers.
     */
    private static boolean isQualifiedPostgresName(String name) {
        boolean quoted = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '"') {
                // A doubled quote inside a quoted identifier toggles twice
                quoted = !quoted;
            } else if (c == '.' && !quoted) {
                return true;
            }
        }
        return false;
    }

    /**
     * Builds a deterministic unique constraint (index) name that fits the identifier length limit of all supported databases:
     * a readable part followed by a hash of the table and column names, which keeps the names of different column lists distinct.
     *
     * @param tableName The owning table
     * @param columns The unique columns
     * @return The constraint name
     */
    static String uniqueConstraintName(String tableName, List<String> columns) {
        return shortConstraintName("UK_", tableName, columns);
    }

    private static String shortConstraintName(String prefix, String tableName, List<String> columns) {
        String name = prefix + sanitize(tableName) + "_" + sanitize(String.join("_", columns));
        // The readable part is ambiguous: the sanitization folds the case and the special characters (the quoted columns
        // "Code" and "code"), and the underscores don't mark the table and column boundaries (the columns a_b and (a, b),
        // or the tables item_a and item). The constraint names are unique per schema in some databases, the hash of
        // the names separated by a character not allowed in identifiers keeps them distinct.
        String hash = constraintNameHash(prefix + '\0' + tableName + '\0' + String.join("\0", columns))
            .substring(0, SHORT_CONSTRAINT_NAME_HASH_LENGTH).toUpperCase(Locale.ENGLISH);
        return name.substring(0, Math.min(name.length(), MAX_SHORT_CONSTRAINT_NAME_LENGTH - hash.length() - 1)) + "_" + hash;
    }

    private record ColumnOptions(@Nullable Integer length,
                                 @Nullable Integer precision,
                                 @Nullable Integer scale,
                                 @Nullable JsonDataType jsonDataType,
                                 boolean reservable,
                                 PersistentProperty property) {
    }
}
