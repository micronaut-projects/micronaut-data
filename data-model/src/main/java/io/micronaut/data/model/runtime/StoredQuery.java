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
package io.micronaut.data.model.runtime;

import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.naming.Named;
import io.micronaut.core.type.Argument;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.query.JoinPath;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A stored computed query. This interface represents the
 *
 * @author graemerocher
 * @since 1.0.0
 * @param <E> The entity type
 * @param <R> The result type
 */
public interface StoredQuery<E, R> extends Named, StoredDataOperation<R> {

    /**
     * The root entity type.
     *
     * @return The root entity type
     */
    Class<E> getRootEntity();

    /**
     * Does the query have a pageable.
     * @return True if it does
     */
    boolean hasPageable();

    /**
     * The query to execute.
     *
     * @return The query to execute
     */
    String getQuery();

    /**
     * The query to execute.
     *
     * @return The query to execute
     */
    String[] getExpandableQueryParts();

    /**
     * The list of query bindings.
     *
     * @return the query bindings
     */
    List<QueryParameterBinding> getQueryBindings();

    /**
     * The query result type. This may differ from the root entity type returned by {@link #getRootEntity()}.
     *
     * @return The query result type
     */
    Class<R> getResultType();

    /**
     * The query result type. This may differ from the root entity type returned by {@link #getRootEntity()}.
     *
     * @return The query result type
     */
    @Override
    Argument<R> getResultArgument();

    /**
     * @return The result data type.
     */
    DataType getResultDataType();

    /**
     * In cases where one needs to differentiate between at higher level query format (like JPA-QL) and a lower level format (like SQL).
     *
     * @return Whether the query is native.
     */
    default boolean isNative() {
        return false;
    }

    /**
     * Is the query a procedure.
     *
     * @return Whether the query is a procedure invocation.
     * @since 4.2.0
     */
    default boolean isProcedure() {
        return false;
    }

    /**
     * Get the operation type.
     *
     * @return The operation type.
     * @since 4.2.0
     */
    OperationType getOperationType();

    /**
     * Returns whether the query returns the actual entity or a Data Transfer Object (DTO) project. Defaults to false.
     *
     * @return Whether the query is a DTO projection query
     */
    default boolean isDtoProjection() {
        return false;
    }

    /**
     * Returns whether the query result is a nullable embedded property of the root entity. Such a result is absent
     * when none of the embedded values is set. Defaults to false.
     *
     * @return Whether the query result is an optional embedded property
     * @since 5.2.0
     */
    default boolean isOptionalEmbeddedProjection() {
        return false;
    }

    /**
     * Returns whether the query is a full-text search that orders its results by relevance score, descending,
     * when its {@code Pageable} or {@code Sort} parameter is unsorted. The query itself leaves the order to that
     * parameter, so a sorted parameter replaces the relevance order. Defaults to false.
     *
     * @return Whether an unsorted pageable or sort orders the results by score
     * @since 5.3.0
     */
    default boolean isScoreOrderedWhenUnsorted() {
        return false;
    }

    /**
     * Whether the score a {@code SearchResults} query projects is a vector distance, decided when the query is
     * compiled: a vector search filtered by a text match, such as {@code searchByTitleSearchAndEmbeddingNear},
     * still scores by distance. Defaults to false.
     *
     * @return Whether the projected score is a vector distance
     * @since 5.3.0
     */
    default boolean isVectorScore() {
        return false;
    }

    /**
     * @return Is this a count query.
     */
    boolean isCount();

    /**
     * The parameter binding. That is the mapping between named query parameters and parameters of the method.
     *
     * @return The parameter binding.
     */
    default Map<String, Object> getQueryHints() {
        return Collections.emptyMap();
    }

    /**
     * @return The all join paths
     * @since 4.8.1
     */
    default Set<JoinPath> getJoinPaths() {
        return Collections.emptySet();
    }

    /**
     * @return Whether a result consumer is present
     */
    boolean hasResultConsumer();

    /**
     * Is with an optimistic lock.
     *
     * @return the result
     */
    default boolean isOptimisticLock() {
        return false;
    }

    /**
     * Gets an indicator telling whether underlying query is raw query.
     *
     * @return true if it is raw query
     */
    boolean isRawQuery();

    /**
     * @return an indicator telling whether query is handling entities with JSON representation (like Oracle Json View)
     * @since 4.0.0
     */
    default boolean isJsonEntity() {
        return false;
    }

    /**
     * Parameter expressions.
     * @return Parameter expressions.
     * @since 4.5.0
     */
    @Experimental
    default Map<String, AnnotationValue<?>> getParameterExpressions() {
        return Map.of();
    }

    /**
     * @return The query limit
     * @since 4.13
     */
    default Limit getQueryLimit() {
        return Limit.UNLIMITED;
    }

    /**
     * @return The runtime sort
     * @since 4.13
     */
    default Sort getSort() {
        return Sort.UNSORTED;
    }

    /**
     * OUT parameters metadata for this stored query (e.g. Oracle RETURNING ... INTO ...).
     * Order corresponds to the order in which OUT parameters must be registered.
     *
     * @return list of OUT parameter bindings or empty if none
     * @since 5.0
     */
    default List<QueryOutParameterBinding> getOutParameterBindings() {
        return List.of();
    }

    /**
     * Describes the operation type.
     */
    enum OperationType {
        /**
         * A query operation.
         */
        QUERY,
        /**
         * A count operation.
         */
        COUNT,
        /**
         * An exists operation.
         */
        EXISTS,
        /**
         * An update operation.
         */
        UPDATE,
        /**
         * An update returning operation.
         */
        UPDATE_RETURNING,
        /**
         * A delete operation.
         */
        DELETE,
        /**
         * An delete returning operation.
         */
        DELETE_RETURNING,
        /**
         * An insert operation.
         */
        INSERT,
        /**
         * An insert returning operation.
         */
        INSERT_RETURNING,
        /**
         * An upsert operation.
         *
         * @since 5.2.0
         */
        UPSERT,
    }
}
