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
package io.micronaut.data.runtime.intercept.async;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.intercept.RepositoryMethodKey;
import io.micronaut.data.intercept.async.DeleteReturningManyAsyncInterceptor;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.operations.DeleteReturningRepositoryOperations;
import io.micronaut.data.operations.RepositoryOperations;
import io.micronaut.data.operations.async.DeleteReturningAsyncRepositoryOperations;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * The default implementation of {@link DeleteReturningManyAsyncInterceptor}.
 *
 * @param <T> The return type
 * @param <R> The result type
 * @author radovanradic
 * @since 5.0.0
 */
@Internal
public final class DefaultDeleteReturningManyAsyncInterceptor<T, R> extends AbstractAsyncInterceptor2<T, Iterable<R>> implements DeleteReturningManyAsyncInterceptor<T, R> {

    /**
     * Default constructor.
     *
     * @param datastore The operations
     */
    DefaultDeleteReturningManyAsyncInterceptor(RepositoryOperations datastore) {
        super(datastore);
    }

    @Override
    public CompletionStage<? extends Iterable<R>> intercept(RepositoryMethodKey methodKey, MethodInvocationContext<T, CompletionStage<? extends Iterable<R>>> context) {
        PreparedQuery<?, R> preparedQuery = prepareQuery(methodKey, context);
        if (operations instanceof DeleteReturningRepositoryOperations
            && asyncDatastoreOperations instanceof DeleteReturningAsyncRepositoryOperations deleteReturningOperations
            && preparedQuery.getResultType() == preparedQuery.getRootEntity()) {
            // a query of the method's own can be about more rows than that of the entity
            Optional<Object> deleteEntity = isGeneratedForEntity(preparedQuery) ? findEntityParameter(context, Object.class) : Optional.empty();
            if (deleteEntity.isPresent()) {
                return toDeclaredCollection(context, deleteReturningOperations.<Object, R>deleteReturning(getDeleteReturningOperation(context, deleteEntity.get()))
                    .thenApply(deleted -> deleted == null ? List.<R>of() : List.of(deleted)));
            }
            // several entities are bound one by one, whoever wrote the query
            Optional<Iterable<Object>> deleteEntities = findEntitiesParameter(context, Object.class);
            if (deleteEntities.isPresent()) {
                return toDeclaredCollection(context, deleteReturningOperations.deleteAllReturning(getDeleteReturningBatchOperation(context, deleteEntities.get())));
            }
        }
        return toDeclaredCollection(context, asyncDatastoreOperations.execute(preparedQuery));
    }
}
