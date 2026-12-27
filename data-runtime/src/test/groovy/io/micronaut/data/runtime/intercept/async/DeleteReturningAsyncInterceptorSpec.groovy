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
package io.micronaut.data.runtime.intercept.async

import io.micronaut.aop.MethodInvocationContext
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.type.Argument
import io.micronaut.core.type.MutableArgumentValue
import io.micronaut.core.type.ReturnType
import io.micronaut.data.intercept.RepositoryMethodKey
import io.micronaut.data.intercept.annotation.DataMethod
import io.micronaut.data.model.runtime.PreparedQuery
import io.micronaut.data.model.runtime.StoredQuery
import io.micronaut.data.operations.DeleteReturningRepositoryOperations
import io.micronaut.data.operations.async.AsyncCapableRepository
import io.micronaut.data.operations.async.AsyncRepositoryOperations
import io.micronaut.data.operations.async.DeleteReturningAsyncRepositoryOperations
import io.micronaut.data.runtime.query.PreparedQueryResolver
import io.micronaut.data.runtime.query.StoredQueryResolver
import io.micronaut.inject.ExecutableMethod
import spock.lang.Specification

import java.util.concurrent.CompletableFuture

class DeleteReturningAsyncInterceptorSpec extends Specification {

    void "runs the query where the async operations do not support delete returning"() {
        given:
            def async = Mock(AsyncRepositoryOperations)
            def operations = operations(async)
            def context = context(returned)

        when:
            def result = (many ? new DefaultDeleteReturningManyAsyncInterceptor(operations) : new DefaultDeleteReturningOneAsyncInterceptor(operations))
                .intercept(new RepositoryMethodKey(this, Stub(ExecutableMethod)), context)

        then:
            1 * async.execute(_) >> CompletableFuture.completedFuture(["deleted"])
            0 * async._
            result.toCompletableFuture().get() == expected

        where:
            many  | returned                | expected
            false | Argument.of(String)     | "deleted"
            true  | Argument.listOf(String) | ["deleted"]
    }

    void "deletes the entity where the async operations support delete returning"() {
        given:
            def async = Mock(DeleteReturningAsyncRepositoryOperations)
            def operations = operations(async)
            def context = context(returned)

        when:
            def result = (many ? new DefaultDeleteReturningManyAsyncInterceptor(operations) : new DefaultDeleteReturningOneAsyncInterceptor(operations))
                .intercept(new RepositoryMethodKey(this, Stub(ExecutableMethod)), context)

        then:
            1 * async.deleteReturning({ it.entity == "entity" }) >> CompletableFuture.completedFuture("deleted")
            0 * async._
            result.toCompletableFuture().get() == expected

        where:
            many  | returned                | expected
            false | Argument.of(String)     | "deleted"
            true  | Argument.listOf(String) | ["deleted"]
    }

    private Operations operations(AsyncRepositoryOperations async) {
        def preparedQuery = Stub(PreparedQuery) {
            getRootEntity() >> String
            getResultType() >> String
        }
        return Stub(Operations) {
            getConversionService() >> ConversionService.SHARED
            it.async() >> async
            resolveQuery(_ as MethodInvocationContext) >> Stub(StoredQuery) {
                hasPageable() >> false
            }
            resolveQuery(_, _, _) >> preparedQuery
        }
    }

    // a repository method that takes the entity
    private MethodInvocationContext<Object, Object> context(Argument<?> returned) {
        return Stub(MethodInvocationContext) {
            getParameterValues() >> (["entity"] as Object[])
            getArguments() >> ([Argument.of(String, "entity")] as Argument[])
            getParameters() >> [entity: Stub(MutableArgumentValue) { getValue() >> "entity" }]
            stringValue(DataMethod.NAME, _) >> { name, role -> role == "entity" ? Optional.of("entity") : Optional.empty() }
            getReturnType() >> Stub(ReturnType) {
                getType() >> CompletableFuture
                asArgument() >> Argument.of(CompletableFuture, returned)
            }
        }
    }

    private interface Operations extends DeleteReturningRepositoryOperations, AsyncCapableRepository, StoredQueryResolver, PreparedQueryResolver {
    }
}
