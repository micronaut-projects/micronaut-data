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
package io.micronaut.data.runtime.mapper.sql;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.vector.search.Score;
import io.micronaut.data.model.vector.search.ScoringFunction;
import io.micronaut.data.model.vector.search.SearchResult;
import io.micronaut.data.model.vector.search.SearchResults;
import io.micronaut.data.model.vector.search.Similarity;
import io.micronaut.data.runtime.operations.internal.sql.SimilarityNormalizer;
import io.micronaut.data.runtime.mapper.ResultReader;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Internal row mapper that composes entity payloads with vector score/similarity metadata.
 *
 * <p>The mapper expects the SQL projection to include a score column identified by {@code scoreAlias}.
 * When a {@link ScoringFunction} is provided, normalized similarity is derived via
 * {@link SimilarityNormalizer}; otherwise similarity is omitted.</p>
 *
 * @param <R> native row/result-set type
 * @param <E> mapped entity type
 * @since 5.0.0
 */
@Internal
public final class SearchResultsMapper<R, E> {

    private final SqlTypeMapper<R, E> entityMapper;
    private final ResultReader<R, String> resultReader;
    private final String scoreAlias;
    @Nullable
    private final ScoringFunction scoringFunction;
    private final List<String> highlightedProperties;

    /**
     * @param entityMapper Entity mapper used to map each row entity payload
     * @param resultReader Reader used to extract score alias values
     * @param scoreAlias Result column alias containing the score value
     */
    public SearchResultsMapper(SqlTypeMapper<R, E> entityMapper,
                               ResultReader<R, String> resultReader,
                               String scoreAlias) {
        this(entityMapper, resultReader, scoreAlias, null);
    }

    /**
     * @param entityMapper Entity mapper used to map each row entity payload
     * @param resultReader Reader used to extract score alias values
     * @param scoreAlias Result column alias containing the score value
     * @param scoringFunction Optional scoring function used to compute normalized similarity
     */
    public SearchResultsMapper(SqlTypeMapper<R, E> entityMapper,
                               ResultReader<R, String> resultReader,
                               String scoreAlias,
                               @Nullable ScoringFunction scoringFunction) {
        this(entityMapper, resultReader, scoreAlias, scoringFunction, List.of());
    }

    /**
     * @param entityMapper The entity mapper
     * @param resultReader The result reader
     * @param scoreAlias The score column alias
     * @param scoringFunction The vector scoring function, or {@code null} for a text search
     * @param highlightedProperties The properties whose highlighted fragments the query projects, see
     * {@link TextSearchSupport#highlightAlias(String)}
     */
    public SearchResultsMapper(SqlTypeMapper<R, E> entityMapper,
                               ResultReader<R, String> resultReader,
                               String scoreAlias,
                               @Nullable ScoringFunction scoringFunction,
                               List<String> highlightedProperties) {
        this.entityMapper = entityMapper;
        this.resultReader = resultReader;
        this.scoreAlias = scoreAlias;
        this.scoringFunction = scoringFunction;
        this.highlightedProperties = highlightedProperties;
    }

    /**
     * Maps all rows from the provided result set into {@link SearchResults}.
     *
     * @param rs Result set/row stream handle
     * @param entityType Entity type to map
     * @return Mapped search results
     */
    public SearchResults<E> mapAll(R rs, Class<E> entityType) {
        List<SearchResult<E>> out = new ArrayList<>();
        while (hasNext(rs)) {
            SearchResult<E> searchResult = mapOne(rs, entityType);
            if (searchResult != null) {
                out.add(searchResult);
            }
        }
        return SearchResults.of(out);
    }

    /**
     * Maps all rows from the provided result set into {@link io.micronaut.data.model.search.SearchResults}.
     *
     * @param rs Result set/row stream handle
     * @param entityType Entity type to map
     * @return Mapped search results
     * @since 5.3.0
     */
    public io.micronaut.data.model.search.SearchResults<E> mapAllSearchResults(R rs, Class<E> entityType) {
        List<io.micronaut.data.model.search.SearchResult<E>> out = new ArrayList<>();
        while (hasNext(rs)) {
            io.micronaut.data.model.search.SearchResult<E> searchResult = mapOneSearchResult(rs, entityType);
            if (searchResult != null) {
                out.add(searchResult);
            }
        }
        return io.micronaut.data.model.search.SearchResults.of(out);
    }

    /**
     * @param rs Result set/row stream handle
     * @return Whether another row is available
     */
    public boolean hasNext(R rs) {
        return entityMapper.hasNext(rs);
    }

    /**
     * Maps the current row into a {@link SearchResult}.
     *
     * @param rs Result set/row stream handle
     * @param entityType Entity type to map
     * @return mapped result or {@code null} when entity mapping yields no row data
     */
    public @Nullable SearchResult<E> mapOne(R rs, Class<E> entityType) {
        E entity = entityMapper.map(rs, entityType);
        if (entity == null) {
            return null;
        }
        double scoreValue = readScore(rs);
        return new SearchResult<>(entity, new Score(scoreValue), similarity(scoreValue));
    }

    /**
     * Maps the current row into a {@link io.micronaut.data.model.search.SearchResult}.
     *
     * @param rs Result set/row stream handle
     * @param entityType Entity type to map
     * @return mapped result or {@code null} when entity mapping yields no row data
     * @since 5.3.0
     */
    public io.micronaut.data.model.search.@Nullable SearchResult<E> mapOneSearchResult(R rs, Class<E> entityType) {
        E entity = entityMapper.map(rs, entityType);
        if (entity == null) {
            return null;
        }
        double scoreValue = readScore(rs);
        return io.micronaut.data.model.search.SearchResult.of(entity, new Score(scoreValue), similarity(scoreValue), readHighlights(rs));
    }

    private double readScore(R rs) {
        Double scoreValue = resultReader.getRequiredValue(rs, scoreAlias, Double.class);
        return scoreValue == null ? 0d : scoreValue;
    }

    @Nullable
    private Similarity similarity(double scoreValue) {
        return scoringFunction == null ? null : new Similarity(
            SimilarityNormalizer.forScoringFunction(scoringFunction).getSimilarity(scoreValue)
        );
    }

    private Map<String, List<String>> readHighlights(R rs) {
        if (highlightedProperties.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> highlights = new LinkedHashMap<>();
        for (String property : highlightedProperties) {
            String fragment = resultReader.getRequiredValue(rs, TextSearchSupport.highlightAlias(property), String.class);
            highlights.put(property, fragment == null ? List.of() : List.of(fragment));
        }
        return highlights;
    }
}
