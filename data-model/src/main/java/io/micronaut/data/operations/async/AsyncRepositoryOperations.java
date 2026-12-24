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
package io.micronaut.data.operations.async;

import io.micronaut.core.annotation.NonBlocking;
import io.micronaut.core.async.annotation.SingleResult;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * Asynchronous operations for reading data from a backing implementations.
 *
 * @author graemerocher
 * @since 1.0.0
 */
@NonBlocking
public interface AsyncRepositoryOperations {

    /**
     * @return The executor used by this async operations
     */
     Executor getExecutor();

    /**
     * Find one by ID.
     *
     * @param type The type
     * @param id The id
     * @param <T> The generic type
     * @return A completion stage that emits the result
     */
    
    <T> CompletionStage<T> findOne(Class<T> type,  Object id);

    /**
     * Check with a record exists for the given query.
     * @param preparedQuery The query
     * @param <T> The declaring type
     * @return True if it exists
     */
    <T> CompletionStage<Boolean> exists(PreparedQuery<T, Boolean> preparedQuery);

    /**
     * Find one by Query.
     *
     * @param preparedQuery The prepared query
     * @param <T> The generic resultType
     * @param <R> The result type
     * @return A completion stage that emits the result
     */
     <T, R> CompletionStage<R> findOne(PreparedQuery<T, R> preparedQuery);

    /**
     * Find one by ID.
     *
     * @param type The type
     * @param id The id
     * @param <T> The generic type
     * @return A completion stage that emits the result or null if there is no result
     */
    
    <T> CompletionStage<T> findOptional(Class<T> type,  Object id);

    /**
     * Find one by Query.
     *
     * @param preparedQuery The prepared query
     * @param <T> The generic resultType
     * @param <R> The result type
     * @return A completion stage that emits the result or null if there is no result
     */
     <T, R> CompletionStage<R> findOptional(PreparedQuery<T, R> preparedQuery);

    /**
     * Finds all results for the given query.
     * @param pagedQuery The paged query
     * @param <T> The generic type
     * @return A completion stage that emits the results
     */
     <T> CompletionStage<Iterable<T>> findAll(PagedQuery<T> pagedQuery);

    /**
     * Counts all results for the given query.
     * @param pagedQuery The paged query
     * @param <T> The generic type
     * @return A completion stage that emits the count as a long
     */
     <T> CompletionStage<Long> count(PagedQuery<T> pagedQuery);

    /**
     * Finds all results for the given query.
     * @param preparedQuery The prepared query
     * @param <T> The entity type
     * @param <R> The result type
     * @return A completion stage that emits an iterable with all results
     */
     <T, R> CompletionStage<Iterable<R>> findAll(PreparedQuery<T, R> preparedQuery);

    /**
     * Persist the entity returning a possibly new entity.
     * @param operation The entity operation
     * @param <T> The generic type
     * @return A completion stage that emits the entity
     */
     <T> CompletionStage<T> persist(InsertOperation<T> operation);

    /**
     * Updates the entity returning a possibly new entity.
     * @param operation The entity operation
     * @param <T> The generic type
     * @return A completion stage that emits the entity
     */
     <T> CompletionStage<T> update(UpdateOperation<T> operation);

    /**
     * Updates the entities for the given operation.
     *
     * @param operation The operation
     * @param <T> The generic type
     * @return The updated entities
     */
    default  <T> CompletionStage<Iterable<T>> updateAll(UpdateBatchOperation<T> operation) {
        throw new UnsupportedOperationException("The updateAll is required to be implemented.");
    }

    /**
     * Deletes the entity.
     * @param operation The batch operation
     * @param <T> The generic type
     * @return A publisher that emits the number of entities deleted
     */
    @SingleResult
    
    <T> CompletionStage<Number> delete(DeleteOperation<T> operation);

    /**
     * Persist all the given entities.
     * @param operation The batch operation
     * @param <T> The generic type
     * @return The entities, possibly mutated
     */
     <T> CompletionStage<Iterable<T>> persistAll(InsertBatchOperation<T> operation);

    /**
     * Executes an update for the given query and parameter values. If it is possible to
     * return the number of objects updated, then do so.
     * @param preparedQuery The prepared query
     * @return A completion that emits a boolean true if successful
     */
    
    CompletionStage<Number> executeUpdate(PreparedQuery<?, Number> preparedQuery);

    /**
     * Executes a delete batch for the given query and parameter values. If it is possible to
     * return the number of objects updated, then do so.
     * @param preparedQuery The prepared query
     * @return A completion that emits a boolean true if successful
     */
    
    default CompletionStage<Number> executeDelete(PreparedQuery<?, Number> preparedQuery) {
        return executeUpdate(preparedQuery);
    }

    /**
     * Executes the given query with parameter values returning a result.
     *
     * @param preparedQuery The prepared query
     * @param <R>           The result type
     * @return The result
     * @since 4.2.0
     */
    
    default <R> CompletionStage<List<R>> execute(PreparedQuery<?, R> preparedQuery) {
        throw new DataAccessException("Current repository: " + getClass() + " doesn't support method 'execute'!");
    }

    /**
     * Deletes all the entities of the given type.
     * @param operation The batch operation
     * @param <T> The generic type
     * @return A completion that emits a boolean true if successful
     */
     <T> CompletionStage<Number> deleteAll(DeleteBatchOperation<T> operation);

    /**
     * Deletes the entity and returns a deleted result.
     *
     * @param operation The delete returning operation
     * @param <E>       The entity type
     * @param <R>       The result type
     * @return A completion that emits the deleted result
     * @since 5.3.0
     */
    default <E, R> CompletionStage<R> deleteReturning(DeleteReturningOperation<E, R> operation) {
        throw new DataAccessException("Current repository: " + getClass() + " doesn't support method 'deleteReturning'!");
    }

    /**
     * Deletes the entities and returns deleted results.
     *
     * @param operation The delete returning batch operation
     * @param <E>       The entity type
     * @param <R>       The result type
     * @return A completion that emits the deleted results
     * @since 5.3.0
     */
    default <E, R> CompletionStage<List<R>> deleteAllReturning(DeleteReturningBatchOperation<E, R> operation) {
        throw new DataAccessException("Current repository: " + getClass() + " doesn't support method 'deleteAllReturning'!");
    }

    /**
     * Find a page for the given entity and pageable.
     * @param pagedQuery The paged query
     * @param <R> The entity generic type
     * @return The page type
     */
     <R> CompletionStage<Page<R>> findPage(PagedQuery<R> pagedQuery);

}
