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
package io.micronaut.data.model.vector.search;

import org.jspecify.annotations.Nullable;
import io.micronaut.core.annotation.Experimental;

import java.util.List;
import java.util.Objects;

/**
 * Default immutable {@link SearchResults} implementation.
 *
 * <p>The total is at least the number of results: a store that counts the hits with a separate query
 * can count fewer rows than the page holds when rows are deleted in between, so a smaller total is raised
 * to the number of results rather than failing the search. A negative total is rejected.</p>
 *
 * @param <T> entity type
 * @param results matched results
 * @param totalHits total number of hits
 */
@Experimental
record DefaultSearchResults<T>(List<SearchResult<T>> results, long totalHits) implements SearchResults<T> {

    /**
     * @param results matched results
     * @param totalHits total number of hits
     */
    DefaultSearchResults {
        results = List.copyOf(Objects.requireNonNull(results, "results must not be null"));
        if (totalHits < 0) {
            throw new IllegalArgumentException("totalHits must not be negative: " + totalHits);
        }
        totalHits = Math.max(totalHits, results.size());
    }

    /**
     * @param results matched results
     */
    DefaultSearchResults(List<SearchResult<T>> results) {
        this(results, Objects.requireNonNull(results, "results must not be null").size());
    }

    @Override
    public String toString() {
        return "SearchResults[results=" + results + ", totalHits=" + totalHits + ']';
    }
}
