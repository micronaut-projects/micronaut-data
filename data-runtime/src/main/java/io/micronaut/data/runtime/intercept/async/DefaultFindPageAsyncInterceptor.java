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
import org.jspecify.annotations.NonNull;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.intercept.RepositoryMethodKey;
import io.micronaut.data.intercept.async.FindPageAsyncInterceptor;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.operations.RepositoryOperations;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * Default implementation of {@link FindPageAsyncInterceptor}.
 *
 * @author graemerocher
 * @since 1.0.0
 */
public class DefaultFindPageAsyncInterceptor extends AbstractConvertCompletionStageInterceptor<Page<Object>> implements FindPageAsyncInterceptor<Object> {

    /**
     * Default constructor.
     *
     * @param datastore The operations
     */
    protected DefaultFindPageAsyncInterceptor(@NonNull RepositoryOperations datastore) {
        super(datastore);
    }

    @Override
    protected CompletionStage<?> interceptCompletionStage(RepositoryMethodKey methodKey, MethodInvocationContext<Object, CompletionStage<Page<Object>>> context) {
        if (context.hasAnnotation(Query.class)) {
            PreparedQuery<?, ?> preparedQuery = prepareQuery(methodKey, context);
            // The caller's pageable: the prepared query's one also holds the sort of the stored query
            Pageable pageable = getPageable(context);
            if (!preparedQuery.getPageable().requestTotal()) {
                return asyncDatastoreOperations.findAll(preparedQuery)
                    .thenApply(objects -> {
                        List<Object> resultList = CollectionUtils.iterableToList((Iterable<Object>) objects);
                        return Page.of(resultList, pageable, null);
                    });
            }
            PreparedQuery<?, Number> countQuery = prepareCountQuery(methodKey, context);
            return asyncDatastoreOperations.findOne(countQuery)
                .thenCompose(total -> asyncDatastoreOperations.findAll(preparedQuery)
                    .thenApply(objects -> {
                        List<Object> resultList = CollectionUtils.iterableToList((Iterable<Object>) objects);
                        return Page.of(resultList, pageable, total.longValue());
                    }));
        }
        return asyncDatastoreOperations.findPage(getPagedQuery(context));
    }

}
