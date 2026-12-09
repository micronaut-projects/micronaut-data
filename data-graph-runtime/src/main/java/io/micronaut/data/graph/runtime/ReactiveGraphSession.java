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
package io.micronaut.data.graph.runtime;

import io.micronaut.core.annotation.Experimental;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Runs queries against a graph database within the current reactive connection or transaction.
 * Implemented by each graph database module with a reactive driver.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
public interface ReactiveGraphSession {

    /**
     * Runs a query and streams its rows as the database returns them.
     *
     * @param query      The query
     * @param parameters The parameters, already encoded for the database
     * @return The rows
     */
    Flux<GraphRecord> stream(String query, Map<String, Object> parameters);

    /**
     * Runs a query and reads all its rows and the number of changes it made.
     *
     * @param query      The query
     * @param parameters The parameters, already encoded for the database
     * @return The result
     */
    Mono<GraphResult> run(String query, Map<String, Object> parameters);
}
