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
package io.micronaut.data.runtime.intercept.async;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.NonNull;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.ReturnType;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.operations.RepositoryOperations;
import io.micronaut.data.operations.async.AsyncCapableRepository;
import io.micronaut.data.operations.async.AsyncRepositoryOperations;
import io.micronaut.data.runtime.intercept.AbstractQueryInterceptor;

import java.util.concurrent.CompletionStage;

/**
 * Abstract asynchronous interceptor implementation.
 *
 * @param <T> The declaring type
 * @param <R> The result type.
 * @author Denis Stepanov
 * @since 4.2.0
 */
@Internal
abstract sealed class AbstractAsyncInterceptor2<T, R> extends AbstractQueryInterceptor<T, CompletionStage<? extends R>> permits DefaultProcedureReturningManyAsyncInterceptor, DefaultInsertReturningManyAsyncInterceptor, DefaultUpdateReturningManyAsyncInterceptor, DefaultDeleteReturningManyAsyncInterceptor {

    @NonNull
    protected final AsyncRepositoryOperations asyncDatastoreOperations;

    /**
     * Default constructor.
     *
     * @param datastore The operations
     */
    protected AbstractAsyncInterceptor2(@NonNull RepositoryOperations datastore) {
        super(datastore);
        if (datastore instanceof AsyncCapableRepository asyncCapableRepository) {
            this.asyncDatastoreOperations = asyncCapableRepository.async();
        } else {
            throw new DataAccessException("Datastore of type [" + datastore.getClass() + "] does not support asynchronous operations");
        }
    }

    @Override
    protected final Argument<?> getReturnType(MethodInvocationContext<?, ?> context) {
        return findReturnType(context, Argument.OBJECT_ARGUMENT);
    }

    // Sonar java:S1872 -- Kotlin coroutines are an optional dependency, so the Flow class cannot be referenced
    @SuppressWarnings("java:S1872")
    protected final Argument<?> findReturnType(MethodInvocationContext<?, ?> context, Argument<?> defaultArg) {
        ReturnType<?> returnType = context.getReturnType();
        if (context.isSuspend() && !returnType.getType().getName().equals("kotlinx.coroutines.flow.Flow")) {
            return returnType.asArgument();
        }
        return returnType.asArgument().getFirstTypeVariable().orElse(defaultArg);
    }

    /**
     * Converts the results to the collection that the method declares, such as a set.
     *
     * @param context The context
     * @param results The results
     * @param <E>     The element type
     * @return The results in the declared collection
     */
    @SuppressWarnings("unchecked")
    protected final <E> CompletionStage<Iterable<E>> toDeclaredCollection(MethodInvocationContext<?, ?> context,
                                                                         CompletionStage<? extends Iterable<E>> results) {
        Argument<?> type = getReturnType(context);
        return results.thenApply(found -> type.isInstance(found) ? found
            : (Iterable<E>) operations.getConversionService().convertRequired(found, type));
    }

}
