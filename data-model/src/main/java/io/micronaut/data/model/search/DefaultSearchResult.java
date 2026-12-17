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
import io.micronaut.data.model.vector.search.Similarity;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Default immutable {@link SearchResult} implementation.
 *
 * @param <T> The entity type
 * @param entity The matched entity
 * @param score The computed score
 * @param similarity The normalized similarity
 * @param rawHighlights The raw highlighted fragments by property name
 * @since 5.3.0
 */
@Experimental
record DefaultSearchResult<T>(T entity,
                              Score score,
                              @Nullable Similarity similarity,
                              Map<String, List<String>> rawHighlights) implements SearchResult<T> {

    DefaultSearchResult {
        Objects.requireNonNull(entity, "entity must not be null");
        Objects.requireNonNull(score, "score must not be null");
        rawHighlights = copyHighlights(rawHighlights);
    }

    private static Map<String, List<String>> copyHighlights(@Nullable Map<String, List<String>> highlights) {
        if (highlights == null || highlights.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> copy = new LinkedHashMap<>(highlights.size());
        highlights.forEach((property, fragments) -> copy.put(
            Objects.requireNonNull(property, "highlight property must not be null"),
            fragments == null ? List.of() : List.copyOf(fragments)));
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public Map<String, List<String>> highlights() {
        if (rawHighlights.isEmpty()) {
            return rawHighlights;
        }
        Map<String, List<String>> escaped = new LinkedHashMap<>(rawHighlights.size());
        rawHighlights.forEach((property, fragments) -> escaped.put(property, fragments.stream().map(DefaultSearchResult::escapeFragment).toList()));
        return Collections.unmodifiableMap(escaped);
    }

    private static String escapeFragment(String fragment) {
        StringBuilder sb = new StringBuilder(fragment.length() + 16);
        for (int i = 0; i < fragment.length(); i++) {
            char c = fragment.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString().replace("&lt;em&gt;", "<em>").replace("&lt;/em&gt;", "</em>");
    }

    @Override
    public String toString() {
        return "SearchResult[entity=" + entity + ", score=" + score + ", similarity=" + similarity + ", rawHighlights=" + rawHighlights + ']';
    }
}
