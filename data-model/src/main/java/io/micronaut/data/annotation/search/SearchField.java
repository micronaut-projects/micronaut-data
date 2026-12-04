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
package io.micronaut.data.annotation.search;

import io.micronaut.core.annotation.Experimental;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a property as part of the full-text search index of a {@link Searchable} entity.
 *
 * <p>The annotation is repeatable so one property can carry multiple search field mappings (for example
 * {@link SearchFieldType#TEXT} together with {@link SearchFieldType#KEYWORD} or
 * {@link SearchFieldType#AUTOCOMPLETE}). Elasticsearch and OpenSearch also index a
 * {@link SearchFieldType#TEXT} field with a {@code keyword} sub-field for exact matches and sorting.</p>
 *
 * @since 5.3.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Repeatable(SearchFields.class)
@Experimental
public @interface SearchField {

    /**
     * The annotation name.
     */
    String ANNOTATION_NAME = SearchField.class.getName();

    /**
     * The {@code weight} member.
     */
    String MEMBER_WEIGHT = "weight";

    /**
     * The {@code type} member.
     */
    String MEMBER_TYPE = "type";

    /**
     * The name of the {@link #highlightable()} member.
     */
    String MEMBER_HIGHLIGHTABLE = "highlightable";

    /**
     * The fuzzy member.
     */
    String MEMBER_FUZZY = "fuzzy";

    /**
     * Optional name of the field in the search index. Defaults to the persisted property name.
     *
     * @return The field name
     */
    String name() default "";

    /**
     * How the field is indexed. Elasticsearch and OpenSearch map {@link SearchFieldType#KEYWORD} and
     * {@link SearchFieldType#AUTOCOMPLETE} fields accordingly; the SQL stores and MongoDB index every
     * search field as analysed text, whatever its type.
     *
     * @return The field type
     */
    SearchFieldType type() default SearchFieldType.TEXT;

    /**
     * How much a match in this field contributes to the relevance score.
     *
     * @return The weight
     */
    SearchWeight weight() default SearchWeight.MEDIUM;

    /**
     * Optional analyzer name, read by Elasticsearch and OpenSearch only; an empty value uses the
     * analyzer of the entity {@link Searchable#language()}. MongoDB Search takes its analyzer from the
     * index ({@code @MongoSearchIndex}) and the SQL stores from the entity language.
     *
     * @return The analyzer name
     */
    String analyzer() default "";

    /**
     * Whether the field is highlighted by default: a {@code search} method returning {@code SearchResults}
     * projects the highlighted fragment of every highlightable field it searches, and
     * {@code SearchQuery.highlight()} without arguments requests the highlightable fields.
     *
     * @return True if highlightable
     */
    boolean highlightable() default false;

    /**
     * Whether the field is indexed for fuzzy matching where that needs an index of its own: on
     * PostgreSQL schema generation adds a {@code pg_trgm} GIN index over the column, which the
     * {@code SearchFuzzy} keyword and {@code SearchQuery.fuzzy} use. Fuzzy queries run without the index too.
     *
     * @return True to index the field for fuzzy matching
     * @since 5.3.0
     */
    boolean fuzzy() default false;
}
