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
package io.micronaut.data.model.query.builder.sql;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.IgnoreWhere;
import io.micronaut.data.annotation.Join;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.OrderBy;
import io.micronaut.data.annotation.QueryResult;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.annotation.sql.JoinColumn;
import io.micronaut.data.annotation.sql.JoinColumns;
import io.micronaut.data.annotation.sql.SqlMembers;
import io.micronaut.data.exceptions.MappingException;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.naming.NamingStrategy;
import io.micronaut.data.model.query.JoinPath;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Builds nested SQL/JSON projections for repositories annotated with
 * {@link QueryResult} of type {@link QueryResult.Type#JSON}.
 *
 * Supported dialects: {@link Dialect#POSTGRES} and {@link Dialect#ORACLE}.
 *
 * @author Vinit Shinde
 * @since 5.3.0
 */
@Internal
public final class NestedJsonQueryBuilder {

    private static final String JSON_PROPERTY_ANNOTATION = "com.fasterxml.jackson.annotation.JsonProperty";
    private static final String JSON_IGNORE_ANNOTATION = "com.fasterxml.jackson.annotation.JsonIgnore";
    private static final String SERDE_CONFIG_ANNOTATION = "io.micronaut.serde.config.annotation.SerdeConfig";
    private static final String SERDE_IGNORED_ANNOTATION = "io.micronaut.serde.config.annotation.SerdeConfig$Ignored";
    private static final int POSTGRES_MAX_OBJECT_FIELDS_PER_CALL = 50;

    private final AbstractSqlLikeQueryBuilder sqlQueryBuilder;
    private final Dialect dialect;

    /**
     * Creates a nested JSON query builder.
     *
     * @param sqlQueryBuilder the SQL query builder owning this builder
     */
    public NestedJsonQueryBuilder(AbstractSqlLikeQueryBuilder sqlQueryBuilder) {
        this.sqlQueryBuilder = sqlQueryBuilder;
        this.dialect = sqlQueryBuilder.getDialect();
    }

    /**
     * Checks whether the dialect supports nested SQL/JSON generation.
     *
     * @param dialect the dialect to check
     * @return true if supported
     */
    public static boolean isNestedJsonSupported(Dialect dialect) {
        return dialect == Dialect.POSTGRES || dialect == Dialect.ORACLE;
    }

    /**
     * Checks if the annotation metadata requests a JSON query result.
     *
     * @param annotationMetadata the method/repository annotation metadata
     * @return true if @QueryResult(type = JSON) is present
     */
    public static boolean isNestedJsonQueryResult(AnnotationMetadata annotationMetadata) {
        if (annotationMetadata == null) {
            return false;
        }
        AnnotationValue<QueryResult> queryResultAnn = annotationMetadata.getAnnotation(QueryResult.class);
        return queryResultAnn != null && queryResultAnn.enumValue("type", QueryResult.Type.class)
            .orElse(QueryResult.Type.TABULAR) == QueryResult.Type.JSON;
    }

    /**
     * Builds the complete nested SQL/JSON projection expression.
     *
     * @param entity             the root entity
     * @param rootAlias          the root table alias
     * @param joinPaths          the selected join paths
     * @param annotationMetadata the query annotation metadata
     * @return the SQL projection string (e.g. "json_build_object(...) AS \"DATA\"")
     */
    public String buildNestedJsonProjection(PersistentEntity entity,
                                            @Nullable String rootAlias,
                                            Collection<JoinPath> joinPaths,
                                            AnnotationMetadata annotationMetadata) {
        StringBuilder sb = new StringBuilder();
        appendNestedJsonProjection(sb, entity, rootAlias, joinPaths, annotationMetadata, null);
        return sb.toString();
    }

    void appendNestedJsonProjection(StringBuilder sb,
                                    PersistentEntity entity,
                                    @Nullable String rootAlias,
                                    Collection<JoinPath> joinPaths,
                                    AnnotationMetadata annotationMetadata,
                                    AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        if (!isNestedJsonSupported(dialect)) {
            throw new IllegalArgumentException("Nested JSON query result (@QueryResult(type = JSON)) is not supported for dialect ["
                + dialect + "]. Currently supported dialects are PostgreSQL and Oracle.");
        }

        String alias = rootAlias != null ? rootAlias : sqlQueryBuilder.getAliasName(entity);
        String targetColumn = annotationMetadata.stringValue(QueryResult.class, "column")
            .orElse(QueryResult.DEFAULT_COLUMN);
        JsonDataType jsonDataType = annotationMetadata.enumValue(QueryResult.class, "jsonDataType", JsonDataType.class)
            .orElse(JsonDataType.DEFAULT);
        boolean ignoreWhere = annotationMetadata.hasAnnotation(IgnoreWhere.class);

        Map<String, List<ScopedJoinPath>> fetchPathsByPrefix = groupFetchJoinPaths(joinPaths);

        Set<PersistentEntity> visitedEntities = new HashSet<>();
        visitedEntities.add(entity);

        if (dialect == Dialect.POSTGRES) {
            appendEntityObjectPostgres(sb, entity, alias, fetchPathsByPrefix, joinPaths, visitedEntities, ignoreWhere, queryState);
        } else {
            String rootReturningClause = getOracleRootReturningClause(jsonDataType);
            sb.append("JSON_OBJECT(");
            appendEntityPropertiesOracle(sb, entity, alias, fetchPathsByPrefix, joinPaths, visitedEntities, ignoreWhere, queryState);
            sb.append(" ").append(rootReturningClause).append(")");
        }

        sb.append(AbstractSqlLikeQueryBuilder.AS_CLAUSE);
        boolean escape = sqlQueryBuilder.shouldEscape(entity);
        sb.append(escape ? sqlQueryBuilder.quote(targetColumn) : targetColumn);
    }

    @Nullable
    RenderablePredicate buildInnerFetchExistsPredicate(
        PersistentEntity rootEntity,
        String rootAlias,
        Collection<JoinPath> joinPaths,
        AnnotationMetadata methodMetadata,
        AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState
    ) {
        if (CollectionUtils.isEmpty(joinPaths)) {
            return null;
        }
        List<JoinPath> innerFetchPaths = new ArrayList<>();
        for (JoinPath jp : joinPaths) {
            Join.Type jt = jp.getJoinType();
            if (jt == Join.Type.INNER_FETCH || jt == Join.Type.FETCH) {
                innerFetchPaths.add(jp);
            }
        }
        if (innerFetchPaths.isEmpty()) {
            return null;
        }
        List<JoinPath> leafInnerFetches = new ArrayList<>();
        for (JoinPath candidate : innerFetchPaths) {
            String prefix = candidate.getPath() + ".";
            boolean subsumed = innerFetchPaths.stream().anyMatch(other -> !other.equals(candidate) && other.getPath().startsWith(prefix));
            if (!subsumed) {
                leafInnerFetches.add(candidate);
            }
        }
        boolean ignoreWhere = methodMetadata.hasAnnotation(IgnoreWhere.class);
        return new RenderablePredicate() {
            @Override
            void render(StringBuilder query, PropertyParameterCreator propertyParameterCreator) {
                AtomicInteger aliasCounter = new AtomicInteger(0);
                for (int i = 0; i < leafInnerFetches.size(); i++) {
                    if (i > 0) {
                        query.append(AbstractSqlLikeQueryBuilder.LOGICAL_AND);
                    }
                    Association[] associations = leafInnerFetches.get(i).getAssociationPath();
                    appendInnerFetchExistsStep(query, rootEntity, rootAlias, associations, 0, aliasCounter, ignoreWhere, queryState);
                }
            }
        };
    }

    private void appendInnerFetchExistsStep(StringBuilder sb,
                                            PersistentEntity ownerEntity,
                                            String ownerAlias,
                                            Association[] associations,
                                            int index,
                                            AtomicInteger aliasCounter,
                                            boolean ignoreWhere,
                                            AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        Association association = associations[index];
        if (association.isEmbedded()) {
            if (index + 1 < associations.length) {
                appendInnerFetchExistsStep(sb, ownerEntity, ownerAlias, associations, index + 1, aliasCounter, ignoreWhere, queryState);
            }
            return;
        }
        PersistentEntity targetEntity = association.getAssociatedEntity();
        String subAlias = "ex" + aliasCounter.incrementAndGet() + "_";
        sb.append("EXISTS (SELECT 1")
            .append(AbstractSqlLikeQueryBuilder.FROM_CLAUSE)
            .append(sqlQueryBuilder.getTableName(targetEntity))
            .append(" ")
            .append(subAlias);
        appendJoinTableAndWhereCondition(sb, ownerEntity, ownerAlias, association, targetEntity, subAlias, ignoreWhere, queryState);
        if (index + 1 < associations.length) {
            sb.append(AbstractSqlLikeQueryBuilder.LOGICAL_AND);
            appendInnerFetchExistsStep(sb, targetEntity, subAlias, associations, index + 1, aliasCounter, ignoreWhere, queryState);
        }
        sb.append(")");
    }

    private String getOracleRootReturningClause(JsonDataType jsonDataType) {
        return switch (jsonDataType) {
            case STRING -> "RETURNING CLOB";
            case BLOB -> "RETURNING BLOB";
            default -> "RETURNING JSON";
        };
    }

    private void appendEntityObjectPostgres(StringBuilder sb,
                                            PersistentEntity entity,
                                            String alias,
                                            Map<String, List<ScopedJoinPath>> nestedPaths,
                                            Collection<JoinPath> allJoinPaths,
                                            Set<PersistentEntity> visitedEntities,
                                            boolean ignoreWhere,
                                            AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        int totalFields = countPostgresObjectFields(entity, nestedPaths);
        PostgresObjectEmitter emitter = new PostgresObjectEmitter(sb, totalFields);
        emitter.open();
        appendEntityPropertiesPostgres(emitter, entity, alias, nestedPaths, allJoinPaths, visitedEntities, ignoreWhere, queryState);
        emitter.close();
    }

    private int countPostgresObjectFields(PersistentEntity entity,
                                          Map<String, List<ScopedJoinPath>> nestedPaths) {
        int count = 0;
        Set<String> counted = new HashSet<>();
        List<PersistentProperty> identities = entity.getIdentityProperties();
        for (PersistentProperty identity : identities) {
            if (isIgnored(identity)) {
                continue;
            }
            counted.add(identity.getName());
            if (identity instanceof Embedded embedded) {
                count += countEmbeddedFieldContribution(embedded);
            } else {
                count++;
            }
        }
        if (entity.hasVersion()) {
            PersistentProperty version = entity.getVersion();
            if (!isIgnored(version) && counted.add(version.getName())) {
                count++;
            }
        }
        for (PersistentProperty prop : entity.getPersistentProperties()) {
            if (isIgnored(prop) || !counted.add(prop.getName())) {
                continue;
            }
            if (prop instanceof Association association) {
                if (association.isEmbedded()) {
                    count += countEmbeddedFieldContribution((Embedded) association);
                } else if (nestedPaths.containsKey(association.getName())) {
                    count++;
                }
            } else {
                count++;
            }
        }
        return count;
    }

    private int countEmbeddedFieldContribution(Embedded embedded) {
        if (!isUnwrapped(embedded)) {
            return 1;
        }
        return countUnwrappedEmbeddedFields(embedded);
    }

    private int countUnwrappedEmbeddedFields(Embedded embedded) {
        int count = 0;
        for (PersistentProperty prop : embedded.getAssociatedEntity().getPersistentProperties()) {
            if (isIgnored(prop)) {
                continue;
            }
            if (prop instanceof Embedded nestedEmbedded) {
                count += countEmbeddedFieldContribution(nestedEmbedded);
            } else {
                count++;
            }
        }
        return count;
    }

    private int countEmbeddedSelfFields(Embedded embedded) {
        int count = 0;
        for (PersistentProperty prop : embedded.getAssociatedEntity().getPersistentProperties()) {
            if (isIgnored(prop)) {
                continue;
            }
            if (prop instanceof Embedded nestedEmbedded) {
                count += countEmbeddedFieldContribution(nestedEmbedded);
            } else {
                count++;
            }
        }
        return count;
    }

    private void appendEntityPropertiesPostgres(PostgresObjectEmitter emitter,
                                                PersistentEntity entity,
                                                String alias,
                                                Map<String, List<ScopedJoinPath>> nestedPaths,
                                                Collection<JoinPath> allJoinPaths,
                                                Set<PersistentEntity> visitedEntities,
                                                boolean ignoreWhere,
                                                AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        NamingStrategy namingStrategy = sqlQueryBuilder.getNamingStrategy(entity);
        boolean escape = sqlQueryBuilder.shouldEscape(entity);
        Set<String> emitted = new HashSet<>();

        // 1. Identity properties
        for (PersistentProperty identity : entity.getIdentityProperties()) {
            if (isIgnored(identity)) {
                continue;
            }
            emitted.add(identity.getName());
            if (identity instanceof Embedded embedded) {
                appendEmbeddedAssociationPostgres(emitter, embedded, List.of(embedded), alias, namingStrategy, escape);
            } else {
                emitter.beginField(getJsonPropertyName(identity), true);
                appendColumnRef(emitter.sb(), alias, Collections.emptyList(), identity, namingStrategy, escape);
            }
        }

        // 2. Optimistic @Version property (stored outside getPersistentProperties())
        if (entity.hasVersion()) {
            PersistentProperty version = entity.getVersion();
            if (!isIgnored(version) && emitted.add(version.getName())) {
                emitter.beginField(getJsonPropertyName(version), true);
                appendColumnRef(emitter.sb(), alias, Collections.emptyList(), version, namingStrategy, escape);
            }
        }

        // 3. Persistent non-identity properties
        for (PersistentProperty prop : entity.getPersistentProperties()) {
            if (isIgnored(prop) || !emitted.add(prop.getName())) {
                continue;
            }
            if (prop instanceof Association association) {
                if (association.isEmbedded()) {
                    Embedded embedded = (Embedded) association;
                    appendEmbeddedAssociationPostgres(emitter, embedded, List.of(embedded), alias, namingStrategy, escape);
                } else {
                    List<ScopedJoinPath> pathsForAssoc = nestedPaths.get(association.getName());
                    if (pathsForAssoc != null) {
                        emitter.beginField(getJsonPropertyName(association), true);
                        appendAssociationPostgres(emitter.sb(), entity, alias, association, pathsForAssoc, allJoinPaths, visitedEntities, ignoreWhere, queryState);
                    }
                }
            } else {
                emitter.beginField(getJsonPropertyName(prop), true);
                appendColumnRef(emitter.sb(), alias, Collections.emptyList(), prop, namingStrategy, escape);
            }
        }
    }

    private void appendEntityPropertiesOracle(StringBuilder sb,
                                              PersistentEntity entity,
                                              String alias,
                                              Map<String, List<ScopedJoinPath>> nestedPaths,
                                              Collection<JoinPath> allJoinPaths,
                                              Set<PersistentEntity> visitedEntities,
                                              boolean ignoreWhere,
                                              AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        boolean[] first = {true};
        NamingStrategy namingStrategy = sqlQueryBuilder.getNamingStrategy(entity);
        boolean escape = sqlQueryBuilder.shouldEscape(entity);
        Set<String> emitted = new HashSet<>();

        // 1. Identity properties
        for (PersistentProperty identity : entity.getIdentityProperties()) {
            if (isIgnored(identity)) {
                continue;
            }
            emitted.add(identity.getName());
            if (identity instanceof Embedded embedded) {
                appendEmbeddedAssociationOracle(sb, first, embedded, List.of(embedded), alias, namingStrategy, escape);
            } else {
                beginOracleField(sb, first, getJsonPropertyName(identity));
                appendColumnRef(sb, alias, Collections.emptyList(), identity, namingStrategy, escape);
            }
        }

        // 2. Optimistic @Version property (stored outside getPersistentProperties())
        if (entity.hasVersion()) {
            PersistentProperty version = entity.getVersion();
            if (!isIgnored(version) && emitted.add(version.getName())) {
                beginOracleField(sb, first, getJsonPropertyName(version));
                appendColumnRef(sb, alias, Collections.emptyList(), version, namingStrategy, escape);
            }
        }

        // 3. Persistent non-identity properties
        for (PersistentProperty prop : entity.getPersistentProperties()) {
            if (isIgnored(prop) || !emitted.add(prop.getName())) {
                continue;
            }
            if (prop instanceof Association association) {
                if (association.isEmbedded()) {
                    Embedded embedded = (Embedded) association;
                    appendEmbeddedAssociationOracle(sb, first, embedded, List.of(embedded), alias, namingStrategy, escape);
                } else {
                    List<ScopedJoinPath> pathsForAssoc = nestedPaths.get(association.getName());
                    if (pathsForAssoc != null) {
                        beginOracleField(sb, first, getJsonPropertyName(association));
                        appendAssociationOracle(sb, entity, alias, association, pathsForAssoc, allJoinPaths, visitedEntities, ignoreWhere, queryState);
                    }
                }
            } else {
                beginOracleField(sb, first, getJsonPropertyName(prop));
                appendColumnRef(sb, alias, Collections.emptyList(), prop, namingStrategy, escape);
            }
        }
    }

    private void appendEmbeddedAssociationPostgres(PostgresObjectEmitter parentEmitter,
                                                   Embedded embedded,
                                                   List<Association> embeddedPath,
                                                   String alias,
                                                   NamingStrategy namingStrategy,
                                                   boolean escape) {
        if (isUnwrapped(embedded)) {
            appendEmbeddedMembersPostgres(parentEmitter, embedded, embeddedPath, alias, namingStrategy, escape);
            return;
        }
        parentEmitter.beginField(getJsonPropertyName(embedded), true);
        int fieldCount = countEmbeddedSelfFields(embedded);
        PostgresObjectEmitter childEmitter = new PostgresObjectEmitter(parentEmitter.sb(), fieldCount);
        childEmitter.open();
        appendEmbeddedMembersPostgres(childEmitter, embedded, embeddedPath, alias, namingStrategy, escape);
        childEmitter.close();
    }

    private void appendEmbeddedMembersPostgres(PostgresObjectEmitter emitter,
                                               Embedded embedded,
                                               List<Association> embeddedPath,
                                               String alias,
                                               NamingStrategy namingStrategy,
                                               boolean escape) {
        for (PersistentProperty prop : embedded.getAssociatedEntity().getPersistentProperties()) {
            if (isIgnored(prop)) {
                continue;
            }
            if (prop instanceof Embedded nestedEmbedded) {
                List<Association> nextPath = appendAssociation(embeddedPath, nestedEmbedded);
                appendEmbeddedAssociationPostgres(emitter, nestedEmbedded, nextPath, alias, namingStrategy, escape);
            } else {
                emitter.beginField(getJsonPropertyName(prop), true);
                appendColumnRef(emitter.sb(), alias, embeddedPath, prop, namingStrategy, escape);
            }
        }
    }

    private void appendEmbeddedAssociationOracle(StringBuilder sb,
                                                 boolean[] parentFirst,
                                                 Embedded embedded,
                                                 List<Association> embeddedPath,
                                                 String alias,
                                                 NamingStrategy namingStrategy,
                                                 boolean escape) {
        if (isUnwrapped(embedded)) {
            appendEmbeddedMembersOracle(sb, parentFirst, embedded, embeddedPath, alias, namingStrategy, escape);
            return;
        }
        beginOracleField(sb, parentFirst, getJsonPropertyName(embedded));
        sb.append("JSON_OBJECT(");
        boolean[] childFirst = {true};
        appendEmbeddedMembersOracle(sb, childFirst, embedded, embeddedPath, alias, namingStrategy, escape);
        sb.append(" RETURNING JSON)");
    }

    private void appendEmbeddedMembersOracle(StringBuilder sb,
                                             boolean[] first,
                                             Embedded embedded,
                                             List<Association> embeddedPath,
                                             String alias,
                                             NamingStrategy namingStrategy,
                                             boolean escape) {
        for (PersistentProperty prop : embedded.getAssociatedEntity().getPersistentProperties()) {
            if (isIgnored(prop)) {
                continue;
            }
            if (prop instanceof Embedded nestedEmbedded) {
                List<Association> nextPath = appendAssociation(embeddedPath, nestedEmbedded);
                appendEmbeddedAssociationOracle(sb, first, nestedEmbedded, nextPath, alias, namingStrategy, escape);
            } else {
                beginOracleField(sb, first, getJsonPropertyName(prop));
                appendColumnRef(sb, alias, embeddedPath, prop, namingStrategy, escape);
            }
        }
    }

    private void beginOracleField(StringBuilder sb, boolean[] first, String fieldName) {
        if (!first[0]) {
            sb.append(", ");
        }
        first[0] = false;
        sb.append("'").append(escapeJsonFieldName(fieldName)).append("' VALUE ");
    }

    private void appendColumnRef(StringBuilder sb,
                                 String alias,
                                 List<Association> embeddedPath,
                                 PersistentProperty prop,
                                 NamingStrategy namingStrategy,
                                 boolean escape) {
        validateConverter(prop);
        String transformed = sqlQueryBuilder.getDataTransformerReadValue(alias, prop).orElse(null);
        if (transformed != null) {
            sb.append(transformed);
            return;
        }

        String colName = sqlQueryBuilder.getMappedName(namingStrategy, embeddedPath, prop);
        String quotedCol = escape ? sqlQueryBuilder.quote(colName) : colName;

        if (sqlQueryBuilder.isJsonOrWktGeometry(prop)) {
            if (dialect == Dialect.POSTGRES) {
                sb.append("ST_AsGeoJSON(").append(alias).append(".").append(quotedCol).append(")::json");
            } else {
                sb.append("SDO_UTIL.TO_GEOJSON(").append(alias).append(".").append(quotedCol).append(")");
            }
        } else if (prop.getDataType() == DataType.JSON && dialect == Dialect.POSTGRES) {
            sb.append("to_json(").append(alias).append(".").append(quotedCol).append("::json)");
        } else {
            sb.append(alias).append(".").append(quotedCol);
        }
    }

    private void validateConverter(PersistentProperty property) {
        if (sqlQueryBuilder.isJsonOrWktGeometry(property)) {
            return;
        }
        String converter = property.getAnnotationMetadata().stringValue(MappedProperty.class, "converter")
            .orElseGet(() -> property.getAnnotationMetadata().stringValue(TypeDef.class, "converter").orElse(null));
        if (converter != null && !Object.class.getName().equals(converter)) {
            throw new MappingException("Automatic nested JSON projection does not support attribute converter ["
                + converter + "] on property [" + property.getOwner().getName() + "." + property.getName()
                + "]. Use a SQL read transformer or an explicit @Query for this property.");
        }
    }

    private void appendAssociationPostgres(StringBuilder sb,
                                           PersistentEntity ownerEntity,
                                           String ownerAlias,
                                           Association association,
                                           List<ScopedJoinPath> pathsForAssoc,
                                           Collection<JoinPath> allJoinPaths,
                                           Set<PersistentEntity> visitedEntities,
                                           boolean ignoreWhere,
                                           AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        PersistentEntity targetEntity = association.getAssociatedEntity();
        if (visitedEntities.contains(targetEntity)) {
            throw new MappingException("Cyclic association detected for path [" + association.getName()
                + "] of entity [" + ownerEntity.getName() + "]. Nested JSON projection requires a finite graph.");
        }

        Set<PersistentEntity> nextVisited = new HashSet<>(visitedEntities);
        nextVisited.add(targetEntity);

        String childAlias = resolveChildAlias(association, pathsForAssoc, allJoinPaths);
        boolean isToMany = association.getKind() == Relation.Kind.ONE_TO_MANY || association.getKind() == Relation.Kind.MANY_TO_MANY;
        Map<String, List<ScopedJoinPath>> nextNestedPaths = descendJoinPaths(pathsForAssoc);

        sb.append("(SELECT ");
        if (isToMany) {
            // SQL aggregates return NULL when no child rows exist. Keep collection
            // properties compatible with normal Serialization collection semantics.
            sb.append("COALESCE(json_agg(");
        }
        appendEntityObjectPostgres(sb, targetEntity, childAlias, nextNestedPaths, allJoinPaths, nextVisited, ignoreWhere, queryState);

        if (isToMany) {
            String orderBy = resolveOrderByClause(association, targetEntity, childAlias);
            if (StringUtils.isNotEmpty(orderBy)) {
                sb.append(" ").append(orderBy);
            }
            sb.append("), json_build_array())");
        }

        sb.append(AbstractSqlLikeQueryBuilder.FROM_CLAUSE)
            .append(sqlQueryBuilder.getTableName(targetEntity))
            .append(" ")
            .append(childAlias);

        appendJoinTableAndWhereCondition(sb, ownerEntity, ownerAlias, association, targetEntity, childAlias, ignoreWhere, queryState);

        sb.append(")");
    }

    private void appendAssociationOracle(StringBuilder sb,
                                         PersistentEntity ownerEntity,
                                         String ownerAlias,
                                         Association association,
                                         List<ScopedJoinPath> pathsForAssoc,
                                         Collection<JoinPath> allJoinPaths,
                                         Set<PersistentEntity> visitedEntities,
                                         boolean ignoreWhere,
                                         AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        PersistentEntity targetEntity = association.getAssociatedEntity();
        if (visitedEntities.contains(targetEntity)) {
            throw new MappingException("Cyclic association detected for path [" + association.getName()
                + "] of entity [" + ownerEntity.getName() + "]. Nested JSON projection requires a finite graph.");
        }

        Set<PersistentEntity> nextVisited = new HashSet<>(visitedEntities);
        nextVisited.add(targetEntity);

        String childAlias = resolveChildAlias(association, pathsForAssoc, allJoinPaths);
        boolean isToMany = association.getKind() == Relation.Kind.ONE_TO_MANY || association.getKind() == Relation.Kind.MANY_TO_MANY;
        Map<String, List<ScopedJoinPath>> nextNestedPaths = descendJoinPaths(pathsForAssoc);

        sb.append("(SELECT ");
        if (isToMany) {
            // JSON_ARRAYAGG also returns NULL for an empty child result set.
            sb.append("COALESCE(JSON_ARRAYAGG(JSON_OBJECT(");
        } else {
            sb.append("JSON_OBJECT(");
        }

        appendEntityPropertiesOracle(sb, targetEntity, childAlias, nextNestedPaths, allJoinPaths, nextVisited, ignoreWhere, queryState);

        if (isToMany) {
            sb.append(" RETURNING JSON)");
            String orderBy = resolveOrderByClause(association, targetEntity, childAlias);
            if (StringUtils.isNotEmpty(orderBy)) {
                sb.append(" ").append(orderBy);
            }
            sb.append(" RETURNING JSON), JSON_ARRAY(RETURNING JSON))");
        } else {
            sb.append(" RETURNING JSON)");
        }

        sb.append(AbstractSqlLikeQueryBuilder.FROM_CLAUSE)
            .append(sqlQueryBuilder.getTableName(targetEntity))
            .append(" ")
            .append(childAlias);

        appendJoinTableAndWhereCondition(sb, ownerEntity, ownerAlias, association, targetEntity, childAlias, ignoreWhere, queryState);

        sb.append(")");
    }

    private void appendJoinTableAndWhereCondition(StringBuilder sb,
                                                  PersistentEntity ownerEntity,
                                                  String ownerAlias,
                                                  Association association,
                                                  PersistentEntity targetEntity,
                                                  String childAlias,
                                                  boolean ignoreWhere,
                                                  AbstractSqlLikeQueryBuilder.@Nullable QueryState queryState) {
        boolean escapeOwner = sqlQueryBuilder.shouldEscape(ownerEntity);
        boolean escapeTarget = sqlQueryBuilder.shouldEscape(targetEntity);
        NamingStrategy ownerNamingStrategy = sqlQueryBuilder.getNamingStrategy(ownerEntity);
        NamingStrategy targetNamingStrategy = sqlQueryBuilder.getNamingStrategy(targetEntity);

        AnnotationMetadata annotationMetadata = association.getAnnotationMetadata();
        boolean hasJoinTable = association.getKind() == Relation.Kind.MANY_TO_MANY
            || annotationMetadata.hasAnnotation(SqlQueryBuilderUtils.ANN_JOIN_TABLE)
            || (SqlQueryBuilderUtils.isForeignKeyWithJoinTable(association) && !annotationMetadata.hasAnnotation(JoinColumn.class));

        if (hasJoinTable) {
            appendJoinTableCondition(sb, ownerEntity, ownerAlias, association, targetEntity, childAlias, escapeOwner, escapeTarget);
        } else {
            appendForeignKeyCondition(sb, ownerEntity, ownerAlias, association, targetEntity, childAlias,
                escapeOwner, escapeTarget, ownerNamingStrategy, targetNamingStrategy, annotationMetadata);
        }

        if (!ignoreWhere) {
            sqlQueryBuilder.appendAdditionalWhereExpression(sb, queryState, childAlias, targetEntity.getAnnotationMetadata());
        }
    }

    private void appendJoinTableCondition(StringBuilder sb,
                                          PersistentEntity ownerEntity,
                                          String ownerAlias,
                                          Association association,
                                          PersistentEntity targetEntity,
                                          String childAlias,
                                          boolean escapeOwner,
                                          boolean escapeTarget) {
        Optional<Association> inverseSide = association.getInverseSide().map(Function.identity());
        Association owningAssociation = inverseSide.orElse(association);
        boolean isAssociationOwner = association.getInverseSide().isEmpty();
        PersistentEntity joinTableOwner = owningAssociation.getOwner();
        NamingStrategy joinTableNamingStrategy = sqlQueryBuilder.getNamingStrategy(joinTableOwner);
        AnnotationMetadata jtMetadata = owningAssociation.getAnnotationMetadata();
        boolean escapeJoinTable = sqlQueryBuilder.shouldEscape(joinTableOwner);

        List<String> ownerColumns = quoteColumns(escapeOwner,
            resolveAssociatedColumns(jtMetadata, isAssociationOwner, ownerEntity, sqlQueryBuilder.getNamingStrategy(ownerEntity)));
        List<String> ownerJoinTableColumns = quoteColumns(escapeJoinTable,
            SqlQueryBuilderUtils.resolveJoinTableJoinColumns(jtMetadata, isAssociationOwner, ownerEntity, joinTableNamingStrategy));
        List<String> targetColumns = quoteColumns(escapeTarget,
            resolveAssociatedColumns(jtMetadata, !isAssociationOwner, targetEntity, sqlQueryBuilder.getNamingStrategy(targetEntity)));
        List<String> targetJoinTableColumns = quoteColumns(escapeJoinTable,
            SqlQueryBuilderUtils.resolveJoinTableJoinColumns(jtMetadata, !isAssociationOwner, targetEntity, joinTableNamingStrategy));

        String joinTableName = jtMetadata
            .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, "name")
            .orElseGet(() -> sqlQueryBuilder.getMappedName(joinTableNamingStrategy, owningAssociation));
        String joinTableSchema = jtMetadata
            .stringValue(SqlQueryBuilderUtils.ANN_JOIN_TABLE, SqlMembers.SCHEMA)
            .filter(StringUtils::isNotEmpty)
            .orElseGet(() -> SqlQueryBuilderUtils.getSchemaName(joinTableOwner));
        String quotedTable = escapeJoinTable ? sqlQueryBuilder.quote(joinTableName, true) : joinTableName;
        if (StringUtils.isNotEmpty(joinTableSchema)) {
            String quotedSchema = escapeJoinTable ? sqlQueryBuilder.quote(joinTableSchema, true) : joinTableSchema;
            quotedTable = quotedSchema + "." + quotedTable;
        }
        String jtAlias = childAlias + "_jt_";

        sb.append(" JOIN ").append(quotedTable).append(" ").append(jtAlias).append(" ON ");
        appendColumnMatchPredicates(sb, jtAlias, targetJoinTableColumns, childAlias, targetColumns);
        sb.append(AbstractSqlLikeQueryBuilder.WHERE_CLAUSE);
        appendColumnMatchPredicates(sb, jtAlias, ownerJoinTableColumns, ownerAlias, ownerColumns);
    }

    private void appendForeignKeyCondition(StringBuilder sb,
                                           PersistentEntity ownerEntity,
                                           String ownerAlias,
                                           Association association,
                                           PersistentEntity targetEntity,
                                           String childAlias,
                                           boolean escapeOwner,
                                           boolean escapeTarget,
                                           NamingStrategy ownerNamingStrategy,
                                           NamingStrategy targetNamingStrategy,
                                           AnnotationMetadata annotationMetadata) {
        String mappedBy = annotationMetadata.stringValue(Relation.class, "mappedBy").orElse(null);

        if (StringUtils.isNotEmpty(mappedBy)) {
            // Foreign key is in targetEntity (child) pointing to ownerEntity (parent)
            PersistentPropertyPath mappedByPath = targetEntity.getPropertyPath(mappedBy);
            if (mappedByPath == null) {
                throw new MappingException("Foreign key association with mappedBy references a property that doesn't exist ["
                    + mappedBy + "] of entity: " + targetEntity.getName());
            }
            PersistentProperty mappedByProp = mappedByPath.getProperty();
            AnnotationMetadata fkMetadata = mappedByProp.getAnnotationMetadata();
            List<String> childFkCols = resolveJoinColumnNames(fkMetadata, "name");
            List<String> ownerPkCols = resolveJoinColumnNames(fkMetadata, "referencedColumnName");

            if (childFkCols.isEmpty()) {
                List<Association> pathAssociations = mappedByPath.getAssociations();
                PersistentEntityUtils.traversePersistentProperties(pathAssociations, mappedByProp, (associations, prop) -> {
                    List<Association> fullPath = mergeAssociations(pathAssociations, associations);
                    childFkCols.add(sqlQueryBuilder.getMappedName(targetNamingStrategy, fullPath, prop));
                });
            }
            if (ownerPkCols.isEmpty()) {
                collectIdentityColumns(ownerEntity, ownerNamingStrategy, ownerPkCols);
            }

            sb.append(AbstractSqlLikeQueryBuilder.WHERE_CLAUSE);
            appendColumnMatchPredicates(
                sb,
                childAlias,
                quoteColumns(escapeTarget, childFkCols),
                ownerAlias,
                quoteColumns(escapeOwner, ownerPkCols)
            );
        } else if (association.getKind() == Relation.Kind.MANY_TO_ONE || (association.getKind() == Relation.Kind.ONE_TO_ONE && !association.isForeignKey())) {
            // Foreign key is in ownerEntity (parent) pointing to targetEntity (child)
            List<String> ownerFkCols = resolveJoinColumnNames(annotationMetadata, "name");
            List<String> targetPkCols = resolveJoinColumnNames(annotationMetadata, "referencedColumnName");

            if (ownerFkCols.isEmpty()) {
                PersistentEntityUtils.traversePersistentProperties(association, (associations, prop) ->
                    ownerFkCols.add(sqlQueryBuilder.getMappedName(ownerNamingStrategy, associations, prop))
                );
            }
            if (targetPkCols.isEmpty()) {
                collectIdentityColumns(targetEntity, targetNamingStrategy, targetPkCols);
            }

            sb.append(AbstractSqlLikeQueryBuilder.WHERE_CLAUSE);
            appendColumnMatchPredicates(
                sb,
                childAlias,
                quoteColumns(escapeTarget, targetPkCols),
                ownerAlias,
                quoteColumns(escapeOwner, ownerFkCols)
            );
        } else {
            // Unidirectional ONE_TO_MANY or foreign-key ONE_TO_ONE with explicit @JoinColumn(s) on child table
            List<String> childFkCols = resolveJoinColumnNames(annotationMetadata, "name");
            List<String> ownerPkCols = resolveJoinColumnNames(annotationMetadata, "referencedColumnName");

            if (ownerPkCols.isEmpty()) {
                collectIdentityColumns(ownerEntity, ownerNamingStrategy, ownerPkCols);
            }
            if (childFkCols.isEmpty()) {
                if (ownerPkCols.size() == 1) {
                    childFkCols.add(ownerNamingStrategy.mappedName(ownerEntity.getSimpleName()) + "_id");
                } else {
                    String prefix = ownerNamingStrategy.mappedName(ownerEntity.getSimpleName());
                    for (String ownerCol : ownerPkCols) {
                        childFkCols.add(prefix + "_" + ownerCol);
                    }
                }
            }

            sb.append(AbstractSqlLikeQueryBuilder.WHERE_CLAUSE);
            appendColumnMatchPredicates(
                sb,
                childAlias,
                quoteColumns(escapeTarget, childFkCols),
                ownerAlias,
                quoteColumns(escapeOwner, ownerPkCols)
            );
        }
    }

    private List<String> resolveAssociatedColumns(AnnotationMetadata annotationMetadata,
                                                  boolean associationOwner,
                                                  PersistentEntity entity,
                                                  NamingStrategy namingStrategy) {
        if (sqlQueryBuilder instanceof SqlQueryBuilder standardSqlBuilder) {
            return standardSqlBuilder.resolveJoinTableAssociatedColumns(annotationMetadata, associationOwner, entity, namingStrategy);
        }
        List<String> joinColumns = SqlQueryBuilderUtils.getJoinedColumns(annotationMetadata, associationOwner, "referencedColumnName");
        if (!joinColumns.isEmpty()) {
            return joinColumns;
        }
        List<String> columns = new ArrayList<>();
        collectIdentityColumns(entity, namingStrategy, columns);
        return columns;
    }

    private void collectIdentityColumns(PersistentEntity entity, NamingStrategy namingStrategy, List<String> columns) {
        if (!entity.hasIdentity()) {
            throw new MappingException("Cannot join on entity [" + entity.getName() + "] that has no declared ID");
        }
        List<PersistentProperty> identities = entity.getIdentityProperties();
        if (identities.isEmpty() && entity.hasCompositeIdentity()) {
            identities = List.of(entity.getCompositeIdentity());
        }
        for (PersistentProperty identity : identities) {
            PersistentEntityUtils.traversePersistentProperties(identity, (associations, prop) ->
                columns.add(sqlQueryBuilder.getMappedName(namingStrategy, associations, prop))
            );
        }
    }

    private List<String> resolveJoinColumnNames(AnnotationMetadata annotationMetadata, String memberName) {
        List<String> columns = new ArrayList<>();
        AnnotationValue<JoinColumns> joinColumnsAnn = annotationMetadata.getAnnotation(JoinColumns.class);
        if (joinColumnsAnn != null) {
            for (AnnotationValue<?> jc : joinColumnsAnn.getAnnotations("value")) {
                jc.stringValue(memberName).filter(StringUtils::isNotEmpty).ifPresent(columns::add);
            }
        }
        if (columns.isEmpty()) {
            annotationMetadata.stringValue(JoinColumn.class, memberName)
                .filter(StringUtils::isNotEmpty)
                .ifPresent(columns::add);
        }
        return columns;
    }

    private void appendColumnMatchPredicates(StringBuilder sb,
                                             String leftAlias,
                                             List<String> leftColumns,
                                             String rightAlias,
                                             List<String> rightColumns) {
        if (leftColumns.size() != rightColumns.size() || leftColumns.isEmpty()) {
            throw new IllegalStateException("Un-matching join columns size: "
                + leftColumns.size() + " != " + rightColumns.size() + " " + leftColumns + ", " + rightColumns);
        }
        for (int i = 0; i < leftColumns.size(); i++) {
            if (i > 0) {
                sb.append(AbstractSqlLikeQueryBuilder.LOGICAL_AND);
            }
            sb.append(leftAlias).append(".").append(leftColumns.get(i))
                .append(" = ")
                .append(rightAlias).append(".").append(rightColumns.get(i));
        }
    }

    private List<String> quoteColumns(boolean escape, List<String> columns) {
        if (!escape) {
            return columns;
        }
        List<String> quoted = new ArrayList<>(columns.size());
        for (String col : columns) {
            quoted.add(sqlQueryBuilder.quote(col));
        }
        return quoted;
    }

    private static List<Association> mergeAssociations(List<Association> left, List<Association> right) {
        if (left.isEmpty()) {
            return right;
        }
        if (right.isEmpty()) {
            return left;
        }
        List<Association> merged = new ArrayList<>(left.size() + right.size());
        merged.addAll(left);
        merged.addAll(right);
        return merged;
    }

    private static List<Association> appendAssociation(List<Association> prefix, Association next) {
        List<Association> updated = new ArrayList<>(prefix.size() + 1);
        updated.addAll(prefix);
        updated.add(next);
        return updated;
    }

    private String resolveChildAlias(Association association,
                                     List<ScopedJoinPath> pathsForAssoc,
                                     Collection<JoinPath> allJoinPaths) {
        String currentFullPrefix = null;
        for (ScopedJoinPath sp : pathsForAssoc) {
            String fullPath = sp.joinPath().getPath();
            String remaining = sp.remainingPath();
            int remainingLen = remaining.length();
            if (remaining.equals(association.getName())) {
                if (sp.joinPath().getAlias().isPresent()) {
                    return sqlQueryBuilder.normalizeAlias(sp.joinPath().getAlias().get());
                }
                currentFullPrefix = fullPath;
            } else if (currentFullPrefix == null && fullPath.length() > remainingLen) {
                // Ancestor path prefix of a nested fetch path, e.g. "departments" for "departments.employees"
                int prefixEnd = fullPath.length() - remainingLen + association.getName().length();
                if (prefixEnd <= fullPath.length()) {
                    currentFullPrefix = fullPath.substring(0, prefixEnd);
                }
            }
        }
        if (currentFullPrefix != null) {
            for (JoinPath jp : allJoinPaths) {
                if (jp.getPath().equals(currentFullPrefix) && jp.getAlias().isPresent()) {
                    return sqlQueryBuilder.normalizeAlias(jp.getAlias().get());
                }
            }
        }
        return association.getAliasName();
    }

    @Nullable
    private String resolveOrderByClause(Association association, PersistentEntity targetEntity, String childAlias) {
        AnnotationMetadata metadata = association.getAnnotationMetadata();
        List<AnnotationValue<OrderBy>> orderBys = metadata.getAnnotationValuesByType(OrderBy.class);
        if (!orderBys.isEmpty()) {
            boolean escape = sqlQueryBuilder.shouldEscape(targetEntity);
            StringBuilder orderClause = new StringBuilder();
            for (AnnotationValue<OrderBy> orderBy : orderBys) {
                String propertyName = orderBy.stringValue().orElse(null);
                if (StringUtils.isEmpty(propertyName)) {
                    continue;
                }
                PersistentPropertyPath propertyPath = targetEntity.getPropertyPath(propertyName);
                String columnName;
                if (propertyPath != null) {
                    columnName = sqlQueryBuilder.getMappedName(sqlQueryBuilder.getNamingStrategy(propertyPath), propertyPath);
                } else {
                    PersistentProperty directProperty = targetEntity.getPropertyByName(propertyName);
                    if (directProperty != null) {
                        columnName = directProperty.getPersistedName();
                    } else {
                        throw new MappingException("Cannot order association [" + association.getName()
                            + "] by unknown property [" + propertyName + "] on entity [" + targetEntity.getName() + "]");
                    }
                }
                if (!orderClause.isEmpty()) {
                    orderClause.append(", ");
                }
                orderClause.append(childAlias).append(".").append(escape ? sqlQueryBuilder.quote(columnName) : columnName);
                if (orderBy.booleanValue("descending").orElse(false)) {
                    orderClause.append(" DESC");
                }
                Sort.Order.NullOrdering nullOrdering = orderBy.enumValue("nullOrdering", Sort.Order.NullOrdering.class)
                    .orElse(Sort.Order.NullOrdering.NONE);
                if (nullOrdering == Sort.Order.NullOrdering.FIRST) {
                    orderClause.append(" NULLS FIRST");
                } else if (nullOrdering == Sort.Order.NullOrdering.LAST) {
                    orderClause.append(" NULLS LAST");
                }
            }
            if (!orderClause.isEmpty()) {
                return "ORDER BY " + orderClause;
            }
        }

        PersistentProperty ordProp = targetEntity.getPropertyByName("ord");
        if (ordProp != null) {
            boolean escape = sqlQueryBuilder.shouldEscape(targetEntity);
            return "ORDER BY " + childAlias + "." + (escape ? sqlQueryBuilder.quote(ordProp.getPersistedName()) : ordProp.getPersistedName());
        }

        return null;
    }

    private String getJsonPropertyName(PersistentProperty property) {
        AnnotationMetadata metadata = property.getAnnotationMetadata();
        return metadata.stringValue(SERDE_CONFIG_ANNOTATION, "property")
            .orElseGet(() -> metadata.stringValue(JSON_PROPERTY_ANNOTATION)
                .orElseGet(property::getName));
    }

    private boolean isIgnored(PersistentProperty property) {
        AnnotationMetadata metadata = property.getAnnotationMetadata();
        return metadata.hasAnnotation(JSON_IGNORE_ANNOTATION)
            || metadata.hasAnnotation(SERDE_IGNORED_ANNOTATION)
            || metadata.booleanValue(SERDE_CONFIG_ANNOTATION, "ignored").orElse(false);
    }

    private boolean isUnwrapped(Embedded embedded) {
        return embedded.getAnnotationMetadata().hasAnnotation(JsonUnwrapped.class);
    }

    private String escapeJsonFieldName(String fieldName) {
        return fieldName.replace("'", "''");
    }

    private Map<String, List<ScopedJoinPath>> groupFetchJoinPaths(Collection<JoinPath> joinPaths) {
        Map<String, List<ScopedJoinPath>> map = new LinkedHashMap<>();
        if (CollectionUtils.isEmpty(joinPaths)) {
            return map;
        }
        for (JoinPath jp : joinPaths) {
            if (!jp.getJoinType().isFetch()) {
                continue;
            }
            String path = jp.getPath();
            int dotIndex = path.indexOf('.');
            String topSegment = dotIndex == -1 ? path : path.substring(0, dotIndex);
            map.computeIfAbsent(topSegment, k -> new ArrayList<>()).add(new ScopedJoinPath(path, jp));
        }
        return map;
    }

    private Map<String, List<ScopedJoinPath>> descendJoinPaths(List<ScopedJoinPath> pathsForAssoc) {
        Map<String, List<ScopedJoinPath>> map = new LinkedHashMap<>();
        for (ScopedJoinPath scoped : pathsForAssoc) {
            String remaining = scoped.remainingPath();
            int dotIndex = remaining.indexOf('.');
            if (dotIndex != -1) {
                String nextRemaining = remaining.substring(dotIndex + 1);
                int nextDot = nextRemaining.indexOf('.');
                String topSegment = nextDot == -1 ? nextRemaining : nextRemaining.substring(0, nextDot);
                map.computeIfAbsent(topSegment, k -> new ArrayList<>()).add(new ScopedJoinPath(nextRemaining, scoped.joinPath()));
            }
        }
        return map;
    }

    private record ScopedJoinPath(String remainingPath, JoinPath joinPath) {
    }

    private static final class PostgresObjectEmitter {
        private final StringBuilder sb;
        private final boolean chunked;
        private int fieldIndex;

        private PostgresObjectEmitter(StringBuilder sb, int totalFields) {
            this.sb = sb;
            this.chunked = totalFields > POSTGRES_MAX_OBJECT_FIELDS_PER_CALL;
        }

        private void open() {
            sb.append(chunked ? "(jsonb_build_object(" : "json_build_object(");
        }

        private void beginField(String fieldName, boolean appendSeparator) {
            if (fieldIndex > 0) {
                if (chunked && fieldIndex % POSTGRES_MAX_OBJECT_FIELDS_PER_CALL == 0) {
                    sb.append(") || jsonb_build_object(");
                } else {
                    sb.append(", ");
                }
            }
            fieldIndex++;
            sb.append("'").append(fieldName.replace("'", "''")).append("'");
            if (appendSeparator) {
                sb.append(", ");
            }
        }

        private void close() {
            sb.append(chunked ? "))::json" : ")");
        }

        private StringBuilder sb() {
            return sb;
        }
    }
}
