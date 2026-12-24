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
import io.micronaut.data.intercept.async.UpdateReturningManyAsyncInterceptor;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.operations.DeleteReturningRepositoryOperations;
import io.micronaut.data.operations.RepositoryOperations;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * The default implementation of {@link UpdateReturningManyAsyncInterceptor}.
 *
 * @param <T> The return type
 * @param <R> The result type
 * @author radovanradic
 * @since 5.0.0
 */
@Internal
public final class DefaultUpdateReturningManyAsyncInterceptor<T, R> extends AbstractAsyncInterceptor2<T, Iterable<R>> implements UpdateReturningManyAsyncInterceptor<T, R> {

    /**
     * Default constructor.
     *
     * @param datastore The operations
     */
    DefaultUpdateReturningManyAsyncInterceptor(RepositoryOperations datastore) {
        super(datastore);
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletionStage<? extends Iterable<R>> intercept(RepositoryMethodKey methodKey, MethodInvocationContext<T, CompletionStage<? extends Iterable<R>>> context) {
        PreparedQuery<?, R> preparedQuery = prepareQuery(methodKey, context);
        if (operations instanceof DeleteReturningRepositoryOperations && preparedQuery.getResultType() == preparedQuery.getRootEntity()) {
            // the entity is updated as one, so that its listeners are called
            Optional<Object> entity = findEntityParameter(context, Object.class);
            if (entity.isPresent()) {
                return toDeclaredCollection(context, asyncDatastoreOperations.update(getUpdateOperation(context, entity.get()))
                    .thenApply(updated -> updated == null ? List.<R>of() : List.of((R) updated)));
            }
        }
        return toDeclaredCollection(context, asyncDatastoreOperations.execute(preparedQuery));
    }
}
