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
package io.micronaut.data.model.search;

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.model.vector.search.Score;
import org.jspecify.annotations.Nullable;

import java.util.Iterator;
import java.util.List;

/**
 * Iterable wrapper of full-text, vector and hybrid search results with entity, score and highlights.
 *
 * @param <T> The entity type
 * @since 5.3.0
 */
@Experimental
public interface SearchResults<T> extends Iterable<SearchResult<T>> {

    /**
     * @return The matched results with scores
     */
    List<SearchResult<T>> results();

    /**
     * The total number of hits for the query, which can exceed {@code results().size()} when the
     * results were limited or paged. Defaults to the number of results.
     *
     * <p>Only a store that counts the matches while searching reports a total beyond the returned
     * results: Elasticsearch and OpenSearch do. The SQL stores and MongoDB would need a second query,
     * so they report the number of results returned; use {@code countHits} or a count method for the
     * full count.</p>
     *
     * @return The total hits
     */
    default long totalHits() {
        return results().size();
    }

    /**
     * The highest score among the results, useful to normalize scores that are not comparable
     * across backends.
     *
     * @return The maximum score, or {@code null} when there are no results
     */
    default @Nullable Score maxScore() {
        Score max = null;
        for (SearchResult<T> result : results()) {
            if (max == null || result.score().value() > max.value()) {
                max = result.score();
            }
        }
        return max;
    }

    /**
     * @return Whether there are no results
     */
    default boolean isEmpty() {
        return results().isEmpty();
    }

    /**
     * @return The number of returned results
     */
    default int size() {
        return results().size();
    }

    /**
     * Creates an immutable results wrapper.
     *
     * @param results The matched results
     * @param <T> The entity type
     * @return Search results wrapper
     */
    static <T> SearchResults<T> of(List<SearchResult<T>> results) {
        return new DefaultSearchResults<>(results);
    }

    /**
     * Creates an immutable results wrapper with an explicit total.
     *
     * @param results The matched results
     * @param totalHits The total number of hits
     * @param <T> The entity type
     * @return Search results wrapper
     */
    static <T> SearchResults<T> of(List<SearchResult<T>> results, long totalHits) {
        return new DefaultSearchResults<>(results, totalHits);
    }

    /**
     * Returns an empty immutable results wrapper.
     *
     * @param <T> The entity type
     * @return Empty search results
     */
    @SuppressWarnings("unchecked")
    static <T> SearchResults<T> empty() {
        return (SearchResults<T>) DefaultSearchResults.EMPTY;
    }

    /**
     * Returns an iterator over the matched search results.
     *
     * @return result iterator
     */
    @Override
    default Iterator<SearchResult<T>> iterator() {
        return results().iterator();
    }
}
