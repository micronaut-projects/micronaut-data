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
package io.micronaut.data.neo4j.transaction;

import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.data.neo4j.session.Neo4jDriverRegistration;
import io.micronaut.data.neo4j.session.Neo4jReactiveConnection;
import io.micronaut.transaction.async.AsyncUsingReactiveTransactionOperations;

/**
 * Builds the transaction operations of each driver for methods that return a
 * {@link java.util.concurrent.CompletionStage}. They use the reactive ones, as the asynchronous repositories do.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Factory
final class Neo4jTransactionManagersFactory {

    @EachBean(Neo4jDriverRegistration.class)
    AsyncUsingReactiveTransactionOperations<Neo4jReactiveConnection> buildAsyncTransactionOperations(@Parameter Neo4jReactorTransactionOperations transactionOperations) {
        // a cancelled transaction of Neo4j is rolled back
        return new AsyncUsingReactiveTransactionOperations<>(transactionOperations, true);
    }
}
