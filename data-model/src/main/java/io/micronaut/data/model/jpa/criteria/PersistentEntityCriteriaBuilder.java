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
package io.micronaut.data.model.jpa.criteria;

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.model.search.MatchMode;
import io.micronaut.data.model.search.TextMatchOptions;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;

import java.util.List;

/**
 * The persistent entity criteria builder.
 *
 * @author Denis Stepanov
 * @since 3.2
 */
@Experimental
public interface PersistentEntityCriteriaBuilder extends CriteriaBuilder {

    @Override
    PersistentEntityCriteriaQuery<Object> createQuery();

    @Override
    <T> PersistentEntityCriteriaQuery<T> createQuery(Class<T> resultClass);

    @Override
    PersistentEntityCriteriaQuery<Tuple> createTupleQuery();

    @Override
    <T> PersistentEntityCriteriaUpdate<T> createCriteriaUpdate(Class<T> targetEntity);

    @Override
    <T> PersistentEntityCriteriaDelete<T> createCriteriaDelete(Class<T> targetEntity);

    /**
     * The insert criteria.
     * @param targetEntity The target entity
     * @param <T> The entity type
     * @return The insert criteria
     * @since 5.0
     */
    <T> PersistentEntityCriteriaInsert<T> createCriteriaInsert(Class<T> targetEntity);

    /**
     * Create an ordering.
     *
     * @param x          expression used to define the ordering
     * @param ascending  If ascending should be use
     * @param ignoreCase If ignore case should be used
     * @return ascending ordering corresponding to the expression
     */
    Order sort(Expression<?> x, boolean ascending, boolean ignoreCase);

    /**
     * Create an ordering with an explicit null precedence.
     *
     * @param x              expression used to define the ordering
     * @param ascending      If ascending should be use
     * @param ignoreCase     If ignore case should be used
     * @param nullPrecedence Where to place null values relative to non-null values
     * @return ordering corresponding to the expression
     * @since 5.2
     */
    default Order sort(Expression<?> x, boolean ascending, boolean ignoreCase, Nulls nullPrecedence) {
        return sort(x, ascending, ignoreCase);
    }

    /**
     * OR restriction predicate.
     *
     * @param restrictions The restriction
     * @return a new predicate
     */
    Predicate or(Iterable<Predicate> restrictions);

    /**
     * AND restriction predicate.
     *
     * @param restrictions The restriction
     * @return a new predicate
     */
    Predicate and(Iterable<Predicate> restrictions);

    /**
     * Checks if the expression is empty.
     *
     * @param expression The expression
     * @return a new predicate
     */
    Predicate isEmptyString(Expression<String> expression);

    /**
     * Checks if the expression is not empty.
     *
     * @param expression The expression
     * @return a new predicate
     */
    Predicate isNotEmptyString(Expression<String> expression);

    /**
     * Creates an case-insensitive like predicate.
     *
     * @param x The expression
     * @param pattern The pattern
     * @return a new predicate
     */
    Predicate ilike(Expression<String> x, Expression<String> pattern);

    /**
     * Creates an case-insensitive like predicate.
     *
     * @param x The expression
     * @param pattern The pattern
     * @return a new predicate
     */
    default Predicate ilike(Expression<String> x, String pattern) {
        return ilike(x, literal(pattern));
    }

    /**
     * Checks if the expression x starts with the expression y.
     *
     * @param x The expression
     * @param y The expression
     * @return a new predicate
     */
    Predicate startsWithString(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x ending with the expression y.
     *
     * @param x The expression
     * @param y The expression
     * @return a new predicate
     */
    Predicate endingWithString(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x contains the expression y.
     *
     * @param x The expression
     * @param y The expression
     * @return a new predicate
     */
    Predicate containsString(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x contains the expression y ignoring case.
     *
     * @param x The expression
     * @param y The expression
     * @return a new predicate
     */
    Predicate containsStringIgnoreCase(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x equals a string y ignoring case.
     *
     * @param x The expression
     * @param y The string
     * @return a new predicate
     */
    Predicate equalStringIgnoreCase(Expression<String> x, String y);

    /**
     * Checks if the expression x equals the expression y ignoring case.
     *
     * @param x The expression
     * @param y The string
     * @return a new predicate
     */
    Predicate equalStringIgnoreCase(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x not equals a string y ignoring case.
     *
     * @param x The expression
     * @param y The string
     * @return a new predicate
     */
    Predicate notEqualStringIgnoreCase(Expression<String> x, String y);

    /**
     * Checks if the expression x not equals the expression y ignoring case.
     *
     * @param x The expression
     * @param y The string
     * @return a new predicate
     */
    Predicate notEqualStringIgnoreCase(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x starts with the expression y ignoring case.
     *
     * @param x The expression
     * @param y The string
     * @return a new predicate
     */
    Predicate startsWithStringIgnoreCase(Expression<String> x, Expression<String> y);

    /**
     * Checks if the expression x ending with the expression y ignoring case.
     *
     * @param x The expression
     * @param y The string
     * @return a new predicate
     */
    Predicate endingWithStringIgnoreCase(Expression<String> x, Expression<String> y);

    /**
     * Create a predicate for testing whether the expression satisfies the given pattern.
     * @param x  string expression
     * @param pattern  string expression
     * @return like predicate
     */
    Predicate regex(Expression<String> x, Expression<String> pattern);

    /**
     * Checks if geospatial expression x is within geospatial expression y.
     *
     * @param x The geospatial expression
     * @param y The geospatial expression
     * @return a new predicate
     * @since 5.0
     */
    Predicate geoWithin(Expression<?> x, Expression<?> y);

    /**
     * Checks if geospatial expression x intersects geospatial expression y.
     *
     * @param x The geospatial expression
     * @param y The geospatial expression
     * @return a new predicate
     * @since 5.0
     */
    Predicate geoIntersects(Expression<?> x, Expression<?> y);

    /**
     * Checks if geospatial expression x is within the given distance from geospatial expression y.
     *
     * @param x The geospatial expression
     * @param y The geospatial expression
     * @param distance The distance
     * @return a new predicate
     * @since 5.0
     */
    Predicate near(Expression<?> x, Expression<?> y, Expression<? extends Number> distance);

    /**
     * Checks if array contains given expression. Supported by Azure Cosmos Db and MongoDB.
     *
     * @param x The expression (property)
     * @param y The expression (value to be contained in the array represented by x property in the db)
     * @return a new predicate
     * @since 3.9.0
     */
    Predicate arrayContains(Expression<?> x, Expression<?> y);

    /**
     * Full-text match of the query against a field.
     *
     * @param field The field expression (property)
     * @param query The query string expression
     * @param mode The match mode
     * @return a new predicate
     * @throws UnsupportedOperationException When the criteria builder does not support full-text search
     * @since 5.3.0
     */
    default Predicate textMatch(Expression<?> field, Expression<String> query, MatchMode mode) {
        throw unsupportedTextSearch();
    }

    /**
     * Full-text match of the query against several fields.
     *
     * @param fields The field expressions (properties)
     * @param query The query string expression
     * @param mode The match mode
     * @return a new predicate
     * @throws UnsupportedOperationException When the criteria builder does not support full-text search
     * @since 5.3.0
     */
    default Predicate textMatch(List<Expression<?>> fields, Expression<String> query, MatchMode mode) {
        throw unsupportedTextSearch();
    }

    /**
     * Full-text match of the query against several fields with boosts and fuzziness.
     *
     * @param fields The field expressions (properties)
     * @param query The query string expression
     * @param mode The match mode
     * @param options The boosts, keyed by the property path of a matched field, and the edit distance of a
     * {@link MatchMode#FUZZY} match
     * @return a new predicate
     * @throws IllegalArgumentException When a boost names no matched field, or an edit distance is set with another mode
     * @since 5.3.0
     */
    default Predicate textMatch(List<Expression<?>> fields, Expression<String> query, MatchMode mode, TextMatchOptions options) {
        if (!options.isDefault()) {
            throw new UnsupportedOperationException("Full-text search options are not supported by this criteria builder.");
        }
        return textMatch(fields, query, mode);
    }

    /**
     * The relevance score of a full-text match, usable in a selection or an order.
     *
     * @param fields The field expressions (properties)
     * @param query The query string expression
     * @param mode The match mode
     * @return the score expression
     * @throws UnsupportedOperationException When the criteria builder does not support full-text search
     * @since 5.3.0
     */
    default Expression<Double> searchScore(List<Expression<?>> fields, Expression<String> query, MatchMode mode) {
        throw unsupportedTextSearch();
    }

    /**
     * The relevance score of a full-text match with boosts and fuzziness, usable in a selection or an order.
     *
     * @param fields The field expressions (properties)
     * @param query The query string expression
     * @param mode The match mode
     * @param options The boosts, keyed by the property path of a matched field, and the edit distance of a
     * {@link MatchMode#FUZZY} match
     * @return the score expression
     * @throws IllegalArgumentException When a boost names no matched field, or an edit distance is set with another mode
     * @since 5.3.0
     */
    default Expression<Double> searchScore(List<Expression<?>> fields, Expression<String> query, MatchMode mode, TextMatchOptions options) {
        if (!options.isDefault()) {
            throw new UnsupportedOperationException("Full-text search options are not supported by this criteria builder.");
        }
        return searchScore(fields, query, mode);
    }

    /**
     * The fragment of a field with the matched terms wrapped in {@code &lt;em&gt;} tags, usable in a selection.
     *
     * @param field The field expression (a property)
     * @param query The query string expression
     * @param mode The match mode
     * @return the highlight expression
     * @throws UnsupportedOperationException When the criteria builder does not support full-text search
     * @since 5.3.0
     */
    default Expression<String> searchHighlight(Expression<?> field, Expression<String> query, MatchMode mode) {
        throw unsupportedTextSearch();
    }

    /**
     * The highlighted fragment of a field, analysed with the options' language override when set.
     *
     * @param field The field expression (a property)
     * @param query The query string expression
     * @param mode The match mode
     * @param options The match options
     * @return the highlight expression
     * @throws UnsupportedOperationException When the criteria builder does not support full-text search
     * @since 5.3.0
     */
    default Expression<String> searchHighlight(Expression<?> field, Expression<String> query, MatchMode mode, TextMatchOptions options) {
        if (!options.isDefault()) {
            throw new UnsupportedOperationException("Full-text search options are not supported by this criteria builder.");
        }
        return searchHighlight(field, query, mode);
    }

    /**
     * The exception thrown by the default full-text search methods of a criteria builder that does not support them.
     *
     * @return the exception
     */
    private static UnsupportedOperationException unsupportedTextSearch() {
        return new UnsupportedOperationException("Full-text search is not supported by this criteria builder.");
    }
}
