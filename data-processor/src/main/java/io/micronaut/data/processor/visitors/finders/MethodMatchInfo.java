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
package io.micronaut.data.processor.visitors.finders;

import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.ParameterElement;
import io.micronaut.inject.ast.TypedElement;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The method info. This class describes the pre-computed method handling for a
 * repository and is computed into a {@link DataMethod} annotation
 * which is readable at runtime.
 *
 * @author graemerocher
 * @since 1.0
 */
public final class MethodMatchInfo {

    private final DataMethod.OperationType operationType;
    private final TypedElement resultType;
    private final ClassElement interceptor;

    private final Map<ParameterElement, String> parameterRoles = new HashMap<>(2);
    private boolean dto;
    private boolean optimisticLock;
    private boolean readGeneratedId;

    @Nullable
    private QueryResult queryResult;
    @Nullable
    private QueryResult countQueryResult;
    /**
     * Overrides the result data type resolved from the result type. It is set to {@link DataType#ENTITY}
     * for an embedded property projection, which is then read as a structured result instead of a single value.
     */
    @Nullable
    private DataType resultDataType;
    private boolean optionalEmbeddedProjection;
    private boolean scoreOrderedWhenUnsorted;
    private boolean vectorScore;
    private final List<QueryDefinition> additionalQueries = new ArrayList<>(2);
    private boolean isRawQuery;
    private boolean encodeEntityParameters;

    /**
     * Creates a method info.
     *
     * @param operationType The operation type
     * @param resultType    The result type, can be null for void etc.
     * @param interceptor   The interceptor type to execute at runtime
     */
    public MethodMatchInfo(DataMethod.OperationType operationType, TypedElement resultType, ClassElement interceptor) {
        this.operationType = operationType;
        this.interceptor = interceptor;
        this.resultType = resultType;
    }

    /**
     * @return The operation type
     */
    public DataMethod.OperationType getOperationType() {
        return operationType;
    }

    /**
     * Is the query result a DTO query.
     * @return True if it is
     */
    public boolean isDto() {
        return dto;
    }

    /**
     * Gets optimistic lock value.
     *
     * @return the value
     */
    public boolean isOptimisticLock() {
        return optimisticLock;
    }

    /**
     * Sets optimistic lock value.
     *
     * @param optimisticLock new value
     */
    public void setOptimisticLock(boolean optimisticLock) {
        this.optimisticLock = optimisticLock;
    }

    /**
     * Adds a parameter role. This indicates that a parameter is involved
     * somehow in the query.
     *
     * @param parameter The parameter
     * @param name      The role name
     * @see io.micronaut.data.annotation.TypeRole
     */
    public void addParameterRole(ParameterElement parameter, String name) {
        parameterRoles.put(parameter, name);
    }

    /**
     * @return The parameter roles
     */

    public Map<ParameterElement, String> getParameterRoles() {
        return Collections.unmodifiableMap(parameterRoles);
    }

    /**
     * The computed result type.
     * @return The result type.
     */
    public TypedElement getResultType() {
        return resultType;
    }

    /**
     * The runtime interceptor that will handle the method.
     * @return The runtime interceptor
     */
    @Nullable public ClassElement getRuntimeInterceptor() {
        return interceptor;
    }

    public MethodMatchInfo dto(boolean dto) {
        this.dto = dto;
        return this;
    }

    public MethodMatchInfo queryResult(@Nullable QueryResult queryResult) {
        this.queryResult = queryResult;
        return this;
    }

    public MethodMatchInfo countQueryResult(@Nullable QueryResult countQueryResult) {
        this.countQueryResult = countQueryResult;
        return this;
    }

    public MethodMatchInfo addQueryResult(DataMethod.OperationType operationType,
                                          @Nullable TypedElement resultType,
                                          QueryResult queryResult) {
        return addQueryResult(operationType, resultType, queryResult, false);
    }

    public MethodMatchInfo addQueryResult(DataMethod.OperationType operationType,
                                          @Nullable TypedElement resultType,
                                          QueryResult queryResult,
                                          boolean optimisticLock) {
        additionalQueries.add(new QueryDefinition(operationType, resultType, queryResult, optimisticLock));
        return this;
    }

    public MethodMatchInfo isRawQuery(boolean isRawQuery) {
        this.isRawQuery = isRawQuery;
        return this;
    }

    public MethodMatchInfo encodeEntityParameters(boolean encodeEntityParameters) {
        this.encodeEntityParameters = encodeEntityParameters;
        return this;
    }

    public MethodMatchInfo optimisticLock(boolean optimisticLock) {
        this.optimisticLock = optimisticLock;
        return this;
    }

    /**
     * Sets the result data type, overriding the one resolved from the result type.
     *
     * @param resultDataType The result data type or null to resolve it from the result type
     * @return this
     */
    public MethodMatchInfo resultDataType(@Nullable DataType resultDataType) {
        this.resultDataType = resultDataType;
        return this;
    }

    /**
     * Sets whether the query projects an optional embedded property.
     *
     * @param optionalEmbeddedProjection Whether the projected embedded property is optional
     * @return this
     */
    public MethodMatchInfo optionalEmbeddedProjection(boolean optionalEmbeddedProjection) {
        this.optionalEmbeddedProjection = optionalEmbeddedProjection;
        return this;
    }

    /**
     * Sets whether the query orders by its relevance score when its {@code Pageable} or {@code Sort}
     * parameter is unsorted.
     *
     * @param scoreOrderedWhenUnsorted Whether an unsorted pageable or sort orders by score
     * @return this
     */
    public MethodMatchInfo scoreOrderedWhenUnsorted(boolean scoreOrderedWhenUnsorted) {
        this.scoreOrderedWhenUnsorted = scoreOrderedWhenUnsorted;
        return this;
    }

    /**
     * @return Whether this method should read a generated identity value.
     */
    public boolean shouldReadGeneratedId() {
        return readGeneratedId;
    }

    /**
     * Sets whether this method should read a generated identity value.
     *
     * @param readGeneratedId Whether to read the generated identity value
     * @return This method match information
     */
    public MethodMatchInfo readGeneratedId(boolean readGeneratedId) {
        this.readGeneratedId = readGeneratedId;
        return this;
    }

    public ClassElement getInterceptor() {
        return interceptor;
    }

    @Nullable
    public QueryResult getQueryResult() {
        return queryResult;
    }

    @Nullable
    public QueryResult getCountQueryResult() {
        return countQueryResult;
    }

    public boolean isRawQuery() {
        return isRawQuery;
    }

    public boolean isEncodeEntityParameters() {
        return encodeEntityParameters;
    }

    /**
     * @return The result data type overriding the one resolved from the result type, or null if not overridden
     */
    @Nullable
    public DataType getResultDataType() {
        return resultDataType;
    }

    /**
     * @return Whether the query projects an optional embedded property
     */
    public boolean isOptionalEmbeddedProjection() {
        return optionalEmbeddedProjection;
    }

    /**
     * @return Whether the query orders by its relevance score when its pageable or sort is unsorted
     */
    public boolean isScoreOrderedWhenUnsorted() {
        return scoreOrderedWhenUnsorted;
    }

    /**
     * @param vectorScore Whether the projected {@code SearchResults} score is a vector distance
     * @return this
     * @since 5.3.0
     */
    public MethodMatchInfo vectorScore(boolean vectorScore) {
        this.vectorScore = vectorScore;
        return this;
    }

    /**
     * @return Whether the projected {@code SearchResults} score is a vector distance
     * @since 5.3.0
     */
    public boolean isVectorScore() {
        return vectorScore;
    }

    public List<QueryDefinition> getAdditionalQueries() {
        return Collections.unmodifiableList(additionalQueries);
    }

    public record QueryDefinition(DataMethod.OperationType operationType,
                                  @Nullable TypedElement resultType,
                                  QueryResult queryResult,
                                  boolean optimisticLock) {
    }

}
