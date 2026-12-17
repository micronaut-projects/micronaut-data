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
package io.micronaut.data.search.elasticsearch.transport;

import io.micronaut.data.search.document.runtime.SearchTransport;

/**
 * A {@link SearchTransport} of another implementation, such as a test double, that backs the
 * {@code @ElasticsearchRepository} repositories with the same name as the transport bean, as the
 * {@link ElasticsearchSearchTransport} of each {@code ElasticsearchClient} bean backs the repositories named
 * like the client.
 *
 * @since 5.3.0
 */
public interface ElasticsearchStoreTransport extends SearchTransport {
}
