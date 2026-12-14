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
package io.micronaut.data.search.elasticsearch.operations;

import io.micronaut.data.search.document.runtime.DocumentSearchRepositoryOperations;
import io.micronaut.data.search.document.runtime.SearchQueryExecutor;

/**
 * The repository operations of {@code @ElasticsearchRepository} repositories, one bean for each
 * {@link io.micronaut.data.search.elasticsearch.transport.ElasticsearchStoreTransport} with the same name. A type
 * of its own, so they do not clash with the OpenSearch operations of the same name.
 *
 * @since 5.3.0
 */
public interface ElasticsearchRepositoryOperations extends DocumentSearchRepositoryOperations, SearchQueryExecutor {
}
