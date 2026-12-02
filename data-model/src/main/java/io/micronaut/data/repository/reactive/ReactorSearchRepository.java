/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.repository.reactive;

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.search.SearchQuery;
import io.micronaut.data.model.search.SearchResults;
import reactor.core.publisher.Mono;

/**
 * The Reactor variant of {@link io.micronaut.data.repository.SearchRepository}.
 *
 * @param <E> The entity type
 * @param <ID> The ID type
 * @since 5.3.0
 */
@Experimental
public interface ReactorSearchRepository<E, ID> extends ReactiveStreamsSearchRepository<E, ID> {

    @Override
    Mono<SearchResults<E>> search(String query);

    @Override
    Mono<SearchResults<E>> search(String query, Pageable pageable);

    @Override
    Mono<SearchResults<E>> search(SearchQuery query);

    @Override
    Mono<SearchResults<E>> search(SearchQuery query, Pageable pageable);

    @Override
    Mono<Long> countHits(String query);

    @Override
    Mono<Long> countHits(SearchQuery query);
}
