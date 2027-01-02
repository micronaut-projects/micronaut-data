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
package io.micronaut.data.operations.async;

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * A variation of {@link AsyncRepositoryOperations} that supports delete returning operations.
 *
 * @see io.micronaut.data.operations.DeleteReturningRepositoryOperations
 * @since 5.3.0
 */
@Experimental
public interface DeleteReturningAsyncRepositoryOperations extends AsyncRepositoryOperations {

    /**
     * Deletes the entity and returns a result.
     *
     * @param operation The operation
     * @param <E>       The entity type
     * @param <R>       The result type
     * @return A completion with the deleted entity
     */
    <E, R> CompletionStage<R> deleteReturning(DeleteReturningOperation<E, R> operation);

    /**
     * Deletes the entities and returns a result.
     *
     * @param operation The operation
     * @param <E>       The entity type
     * @param <R>       The result type
     * @return A completion with the deleted entities
     */
    <E, R> CompletionStage<List<R>> deleteAllReturning(DeleteReturningBatchOperation<E, R> operation);
}
