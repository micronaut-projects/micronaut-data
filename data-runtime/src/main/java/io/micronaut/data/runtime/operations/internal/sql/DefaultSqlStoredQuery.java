/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.runtime.operations.internal.sql;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.data.annotation.QueryResult;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport;
import io.micronaut.data.model.runtime.QueryOutParameterBinding;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.QueryResultInfo;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.model.vector.search.ScoringFunction;
import io.micronaut.data.runtime.operations.internal.query.DefaultBindableParametersStoredQuery;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Implementation of {@link SqlStoredQuery}.
 *
 * @param <E> The entity type
 * @param <R> The result type
 * @author Denis Stepanov
 * @since 3.5.0
 */
@Internal
public class DefaultSqlStoredQuery<E, R> extends DefaultBindableParametersStoredQuery<E, R> implements SqlStoredQuery<E, R> {

    private final boolean expandableQuery;
    private final boolean textSearch;
    private final SqlQueryBuilder queryBuilder;
    @Nullable
    private final QueryResultInfo queryResultInfo;
    /**
     * The DTO entity built for this query, with the inputs it was built from. The stored query is shared between
     * threads, the volatile field publishes the immutable holder.
     */
    @SuppressWarnings("java:S3077") // DtoEntity is an immutable record
    @Nullable
    private volatile DtoEntity dtoEntity;
    /**
     * The default vector scoring function resolved for this query, with the support it was resolved by. Resolving
     * it scans the query SQL, the stored query is shared between threads, the volatile field publishes the immutable holder.
     */
    @SuppressWarnings("java:S3077") // DefaultVectorScoringFunction is an immutable record
    @Nullable
    private volatile DefaultVectorScoringFunction defaultVectorScoringFunction;

    /**
     * @param storedQuery             The stored query
     * @param runtimePersistentEntity The persistent entity
     * @param queryBuilder            The query builder
     * @param conversionService       The conversion service
     */
    public DefaultSqlStoredQuery(StoredQuery<E, R> storedQuery,
                                 RuntimePersistentEntity<E> runtimePersistentEntity,
                                 SqlQueryBuilder queryBuilder,
                                 ConversionService conversionService) {
        super(storedQuery, runtimePersistentEntity, conversionService);
        this.queryBuilder = queryBuilder;
        Objects.requireNonNull(storedQuery, "Query cannot be null");
        Objects.requireNonNull(queryBuilder, "Builder cannot be null");
        String[] expandableQueryParts = storedQuery.getExpandableQueryParts();
        List<QueryParameterBinding> queryParameterBindings = storedQuery.getQueryBindings();
        this.expandableQuery = expandableQueryParts.length > 1 && queryParameterBindings.stream().anyMatch(QueryParameterBinding::isExpandable);
        // a vector search filtered by a text match binds a text parameter, but scores by distance
        this.textSearch = !storedQuery.isVectorScore() && SqlStoredQuery.hasTextSearchBinding(queryParameterBindings);
        if (expandableQuery && expandableQueryParts.length != queryParameterBindings.size() + 1) {
            throw new IllegalStateException("Expandable query parts size should be the same as parameters size + 1. " + expandableQueryParts.length + " != 1 + " + queryParameterBindings.size() + " " + storedQuery.getQuery() + " " + Arrays.toString(expandableQueryParts));
        }

        if (storedQuery.getAnnotationMetadata().hasAnnotation(QueryResult.class)) {
            AnnotationValue<QueryResult> queryResultAnn = storedQuery.getAnnotationMetadata().getAnnotation(QueryResult.class);
            if (queryResultAnn != null) {
                QueryResult.Type type = queryResultAnn.enumValue("type", QueryResult.Type.class).orElse(QueryResult.Type.JSON);
                String columnName = queryResultAnn.getRequiredValue("column", String.class);
                JsonDataType jsonDataType = type == QueryResult.Type.JSON ? queryResultAnn.enumValue("jsonDataType", JsonDataType.class).orElse(JsonDataType.DEFAULT) : null;
                queryResultInfo = new QueryResultInfo(type, columnName, jsonDataType);
            } else {
                queryResultInfo = null;
            }
        } else {
            queryResultInfo = null;
        }
    }

    @Override
    @Nullable
    public QueryResultInfo getQueryResultInfo() {
        return queryResultInfo;
    }

    @Override
    public List<QueryOutParameterBinding> getOutParameterBindings() {
        return getStoredQueryDelegate().getOutParameterBindings();
    }

    @Override
    public boolean isExpandableQuery() {
        return expandableQuery;
    }

    @Override
    public boolean isTextSearch() {
        return textSearch;
    }

    @Override
    public @Nullable ScoringFunction getDefaultVectorScoringFunction(VectorScoringDialectSupport vectorScoringSupport) {
        DefaultVectorScoringFunction resolved = defaultVectorScoringFunction;
        if (resolved == null || resolved.vectorScoringSupport() != vectorScoringSupport) {
            resolved = new DefaultVectorScoringFunction(vectorScoringSupport, vectorScoringSupport.defaultScoringFunction(getQuery()));
            defaultVectorScoringFunction = resolved;
        }
        return resolved.scoringFunction();
    }

    @Override
    public Dialect getDialect() {
        return queryBuilder.getDialect();
    }

    @Override
    public SqlQueryBuilder getQueryBuilder() {
        return queryBuilder;
    }

    @Override
    @Nullable
    public Map<QueryParameterBinding, Object> collectAutoPopulatedPreviousValues(E entity) {
        List<QueryParameterBinding> queryBindings = getStoredQueryDelegate().getQueryBindings();
        if (queryBindings.isEmpty()) {
            return null;
        }
        Map<QueryParameterBinding, Object> previousValues = null;
        for (int i = 0; i < queryBindings.size(); i++) {
            QueryParameterBinding binding = queryBindings.get(i);
            if (binding.isAutoPopulated() && binding.isRequiresPreviousPopulatedValue()) {
                Object value = getRequiredPropertyPath(i).getPropertyValue(entity);
                if (value != null) {
                    if (previousValues == null) {
                        previousValues = new HashMap<>();
                    }
                    previousValues.put(binding, value);
                }
            }
        }
        return previousValues == null ? Collections.emptyMap() : previousValues;
    }

    /**
     * Returns the DTO entity stored by {@link #setDtoPersistentEntity} for the same instances of its inputs.
     *
     * @param annotationMetadata     The annotation metadata of the query
     * @param persistentEntity       The root entity of the query
     * @param resultPersistentEntity The entity of the result type
     * @param <T>                    The result type
     * @return The DTO entity, {@code null} when it has to be built
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public <T> RuntimePersistentEntity<T> getDtoPersistentEntity(AnnotationMetadata annotationMetadata,
                                                                 RuntimePersistentEntity<?> persistentEntity,
                                                                 RuntimePersistentEntity<T> resultPersistentEntity) {
        DtoEntity cached = dtoEntity;
        if (cached != null && cached.isFor(annotationMetadata, persistentEntity, resultPersistentEntity)) {
            return (RuntimePersistentEntity<T>) cached.dtoPersistentEntity();
        }
        return null;
    }

    /**
     * Stores the DTO entity built for this query from the given inputs.
     *
     * @param annotationMetadata     The annotation metadata of the query
     * @param persistentEntity       The root entity of the query
     * @param resultPersistentEntity The entity of the result type
     * @param dtoPersistentEntity    The DTO entity
     */
    public void setDtoPersistentEntity(AnnotationMetadata annotationMetadata,
                                       RuntimePersistentEntity<?> persistentEntity,
                                       RuntimePersistentEntity<?> resultPersistentEntity,
                                       RuntimePersistentEntity<?> dtoPersistentEntity) {
        dtoEntity = new DtoEntity(annotationMetadata, persistentEntity, resultPersistentEntity, dtoPersistentEntity);
    }

    /**
     * A DTO entity with the inputs it was built from.
     *
     * @param annotationMetadata     The annotation metadata of the query
     * @param persistentEntity       The root entity of the query
     * @param resultPersistentEntity The entity of the result type
     * @param dtoPersistentEntity    The DTO entity
     */
    private record DtoEntity(AnnotationMetadata annotationMetadata,
                             RuntimePersistentEntity<?> persistentEntity,
                             RuntimePersistentEntity<?> resultPersistentEntity,
                             RuntimePersistentEntity<?> dtoPersistentEntity) {

        // The inputs are compared by identity, other instances get a DTO entity built for them
        @SuppressWarnings("ReferenceEquality")
        boolean isFor(AnnotationMetadata annotationMetadata,
                      RuntimePersistentEntity<?> persistentEntity,
                      RuntimePersistentEntity<?> resultPersistentEntity) {
            return this.annotationMetadata == annotationMetadata
                && this.persistentEntity == persistentEntity
                && this.resultPersistentEntity == resultPersistentEntity;
        }
    }

    private record DefaultVectorScoringFunction(VectorScoringDialectSupport vectorScoringSupport,
                                                @Nullable ScoringFunction scoringFunction) {
    }
}
