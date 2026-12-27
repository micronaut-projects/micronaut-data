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
package io.micronaut.data.r2dbc;

import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * The reactive, async and synchronous methods that delete entities and return them.
 *
 * @param <E> The entity type
 */
public interface DeleteReturningRepository<E> extends ReactorCrudRepository<E, Long> {

    Mono<E> deleteReturning(E entity);

    Flux<E> deleteReturning(Iterable<E> entities);

    CompletionStage<E> removeReturning(E entity);

    CompletionStage<List<E>> removeReturning(Iterable<E> entities);

    List<E> eraseReturning(Iterable<E> entities);
}
