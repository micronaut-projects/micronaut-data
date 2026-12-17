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
package io.micronaut.data.r2dbc.transaction;

/**
 * Marks a {@link io.micronaut.transaction.support.ReactiveTransactionExecutionListener} whose synchronizations belong to
 * the transaction rather than to the connection: the connection status it gets runs their
 * {@link io.micronaut.data.connection.reactive.ReactiveConnectionSynchronization#onComplete()} once the transaction is
 * committed, rolled back or cancelled, also when the transaction runs on a connection of an outer scope.
 * The other listeners get the connection status of the transaction, whose synchronizations follow the lifecycle of the connection.
 */
interface TransactionBoundExecutionListener {
}
