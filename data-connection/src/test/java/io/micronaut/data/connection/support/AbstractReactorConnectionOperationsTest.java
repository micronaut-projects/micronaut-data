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
package io.micronaut.data.connection.support;

import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.reactive.DefaultReactiveConnectionStatus;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertIterableEquals;

/**
 * A scope that reuses a connection starts after the completions of the scopes that ended before their completion finished.
 */
class AbstractReactorConnectionOperationsTest {

    private final List<String> events = new CopyOnWriteArrayList<>();
    private final StubConnectionOperations operations = new StubConnectionOperations();

    @Test
    void aFluxScopeReusingTheConnectionStartsAfterTheCompletingScopes() {
        List<String> values = operations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer -> {
            completing((DefaultReactiveConnectionStatus<String>) outer);
            return operations.withConnectionFlux(ConnectionDefinition.DEFAULT, inner -> Flux.defer(() -> {
                events.add("reused");
                return Flux.just("reused");
            }));
        }).collectList().block();

        assertIterableEquals(List.of("reused"), values);
        assertIterableEquals(List.of("completed", "reused", "closed"), events);
    }

    @Test
    void aMonoScopeReusingTheConnectionStartsAfterTheCompletingScopes() {
        String value = operations.withConnectionMono(ConnectionDefinition.DEFAULT, outer -> {
            completing((DefaultReactiveConnectionStatus<String>) outer);
            return operations.withConnectionMono(ConnectionDefinition.DEFAULT, inner -> Mono.fromCallable(() -> {
                events.add("reused");
                return "reused";
            }));
        }).block();

        assertIterableEquals(List.of("reused"), List.of(value));
        assertIterableEquals(List.of("completed", "reused", "closed"), events);
    }

    @Test
    void aCompletionReusingTheConnectionDoesNotWaitForItself() {
        String value = operations.withConnectionMono(ConnectionDefinition.DEFAULT, outer -> Mono.deferContextual(context -> {
            ((DefaultReactiveConnectionStatus<String>) outer).addCompletingScope(Mono.delay(Duration.ofMillis(100))
                .then(operations.withConnectionMono(ConnectionDefinition.DEFAULT, inner -> Mono.<Void>fromRunnable(() -> events.add("completion reused"))))
                .contextWrite(context));
            return operations.withConnectionMono(ConnectionDefinition.DEFAULT, inner -> Mono.fromCallable(() -> {
                events.add("reused");
                return "reused";
            }));
        })).block(Duration.ofSeconds(10));

        assertIterableEquals(List.of("reused"), List.of(value));
        assertIterableEquals(List.of("completion reused", "reused", "closed"), events);
    }

    private void completing(DefaultReactiveConnectionStatus<String> status) {
        status.addCompletingScope(Mono.delay(Duration.ofMillis(200)).then(Mono.fromRunnable(() -> events.add("completed"))));
    }

    private final class StubConnectionOperations extends AbstractReactorConnectionOperations<String> {

        @Override
        protected Publisher<String> openConnection(ConnectionDefinition definition) {
            return Mono.just("connection");
        }

        @Override
        protected Publisher<Void> closeConnection(String connection, ConnectionDefinition definition) {
            return Mono.fromRunnable(() -> events.add("closed"));
        }
    }
}
