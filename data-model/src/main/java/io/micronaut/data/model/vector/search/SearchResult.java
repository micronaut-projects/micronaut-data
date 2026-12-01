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

import io.micronaut.core.annotation.Experimental;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Single search result containing the entity, its score, an optional normalized similarity for
 * vector searches and optional highlighted fragments for full-text searches.
 *
 * @param <T> The entity type
 * @param entity The matched entity
 * @param score The computed score
 * @param similarity The normalized similarity derived from score when scoring function is known
 * @param rawHighlights Highlighted fragments by property name as the store returns them, empty when
 *                      none were requested. Each fragment is document text with {@code <em>} and
 *                      {@code </em>} around the matched terms and is not HTML-escaped, so it carries any
 *                      markup stored in the document: use {@link #highlights()} to render it as HTML.
 *                      Every store returns at most one fragment per property; its length is
 *                      store-specific (the {@code ts_headline} defaults on PostgreSQL, the
 *                      {@code CTX_DOC.POLICY_SNIPPET} default on Oracle, about 100 characters on
 *                      Elasticsearch and OpenSearch)
 * @since 5.0.0
 */
@Experimental
public record SearchResult<T>(@NonNull T entity,
                              @NonNull Score score,
                              @Nullable Similarity similarity,
                              @NonNull Map<String, List<String>> rawHighlights) {

    /**
     * Canonical constructor copying the highlights.
     *
     * @param entity The matched entity
     * @param score The computed score
     * @param similarity The normalized similarity
     * @param rawHighlights Highlighted fragments by property name, not HTML-escaped
     */
    public SearchResult {
        rawHighlights = copyHighlights(rawHighlights);
    }

    /**
     * Creates a search result without normalized similarity.
     *
     * @param entity matched entity
     * @param score computed score
     */
    public SearchResult(@NonNull T entity, @NonNull Score score) {
        this(entity, score, null, Map.of());
    }

    /**
     * Creates a search result with a normalized similarity and no highlights.
     *
     * @param entity matched entity
     * @param score computed score
     * @param similarity The normalized similarity
     */
    public SearchResult(@NonNull T entity, @NonNull Score score, @Nullable Similarity similarity) {
        this(entity, score, similarity, Map.of());
    }

    /**
     * Creates a full-text search result with highlighted fragments.
     *
     * @param entity matched entity
     * @param score computed score
     * @param rawHighlights Highlighted fragments by property name, not HTML-escaped
     */
    public SearchResult(@NonNull T entity, @NonNull Score score, @NonNull Map<String, List<String>> rawHighlights) {
        this(entity, score, null, rawHighlights);
    }

    /**
     * An immutable copy of the highlights that keeps the order of the properties, as the stores return them
     * in the order the search requested them, and copies each property's fragments.
     */
    private static Map<String, List<String>> copyHighlights(@Nullable Map<String, List<String>> highlights) {
        if (highlights == null || highlights.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> copy = new java.util.LinkedHashMap<>(highlights.size());
        highlights.forEach((property, fragments) -> copy.put(
            java.util.Objects.requireNonNull(property, "highlight property must not be null"),
            fragments == null ? List.of() : List.copyOf(fragments)));
        return java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * The highlighted fragments by property name, safe for an HTML page: the document text of each
     * fragment is HTML-escaped and only the {@code <em>} and {@code </em>} markers around the matched
     * terms remain tags. {@link #rawHighlights()} returns the fragments as the store returned them.
     *
     * @return The escaped fragments by property name, empty when none were requested
     * @since 5.3.0
     */
    public @NonNull Map<String, List<String>> highlights() {
        if (rawHighlights.isEmpty()) {
            return rawHighlights;
        }
        Map<String, List<String>> escaped = new java.util.LinkedHashMap<>(rawHighlights.size());
        rawHighlights.forEach((property, fragments) -> escaped.put(property, fragments.stream().map(SearchResult::escapeFragment).toList()));
        return java.util.Collections.unmodifiableMap(escaped);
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
}
