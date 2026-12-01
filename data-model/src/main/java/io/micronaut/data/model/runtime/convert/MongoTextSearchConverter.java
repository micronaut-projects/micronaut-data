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
package io.micronaut.data.model.runtime.convert;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.data.model.search.MatchMode;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.model.search.SearchQueryParser;
import io.micronaut.data.model.search.SearchTerm;
import io.micronaut.data.model.search.UnsupportedSearchFeatureException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;

/**
 * Converts a search string in the portable grammar into the {@code $search} string of a MongoDB
 * {@code $text} query for a {@link MatchMode}.
 *
 * <p>MongoDB matches any term by default, requires every quoted phrase, and excludes terms prefixed
 * with {@code -}; a term that contains a quote is quoted as a phrase. {@link MatchMode#ALL} is rendered
 * by quoting every term, which MongoDB treats as a required phrase and matches literally, so the terms of
 * an all-terms search are not stemmed.</p>
 *
 * <p>{@code $text} has no grouping, so the {@code OR} alternatives of an any-term search are flattened
 * into one term list. That is exact only when every alternative that can match excludes the same terms
 * and none requires a phrase: {@code coffee -cake OR tea} would otherwise exclude {@code cake} from the
 * {@code tea} alternative too, and a phrase of one alternative would be required by all of them. Such a
 * search string is rejected with {@link UnsupportedSearchFeatureException} rather than run with another
 * meaning, as is {@code OR} in an all-terms search and the prefix and fuzzy modes, which {@code $text}
 * does not have.</p>
 *
 * @since 5.3.0
 */
@Internal
public abstract class MongoTextSearchConverter implements TextSearchQueryConverter {

    private static final String MONGODB_TEXT = "MongoDB $text";

    private final MatchMode mode;

    /**
     * @param mode The match mode this converter renders
     */
    protected MongoTextSearchConverter(MatchMode mode) {
        this.mode = mode;
    }

    /**
     * @param mode The match mode
     * @return The class name of the converter for the mode
     */
    public static String converterFor(MatchMode mode) {
        return switch (mode) {
            case ANY -> Any.class.getName();
            case ALL -> All.class.getName();
            case PHRASE -> Phrase.class.getName();
            case NATIVE -> Native.class.getName();
            case PREFIX, FUZZY -> throw unsupportedMode(mode);
        };
    }

    private static UnsupportedSearchFeatureException unsupportedMode(MatchMode mode) {
        return new UnsupportedSearchFeatureException(mode == MatchMode.PREFIX ? SearchCapability.PREFIX : SearchCapability.FUZZY, MONGODB_TEXT);
    }

    /**
     * Renders a search string as a {@code $text} search string for the mode.
     *
     * @param query The search string
     * @param mode The match mode
     * @return The {@code $search} value
     * @throws UnsupportedSearchFeatureException for a prefix or fuzzy search, or a search string whose
     * {@code OR} alternatives {@code $text} cannot express
     */
    public static String render(@Nullable String query, MatchMode mode) {
        if (mode == MatchMode.PREFIX || mode == MatchMode.FUZZY) {
            throw unsupportedMode(mode);
        }
        if (query == null) {
            return "";
        }
        if (mode == MatchMode.NATIVE) {
            // the caller wrote $text search syntax
            return query;
        }
        if (mode == MatchMode.PHRASE) {
            String phrase = query.replace("\"", "").trim();
            return phrase.isEmpty() ? "" : quote(phrase);
        }
        List<List<SearchTerm>> groups = alternatives(SearchQueryParser.parse(query));
        if (groups.size() > 1) {
            requireFlattenable(groups, mode);
        }
        StringJoiner joiner = new StringJoiner(" ");
        for (List<SearchTerm> group : groups) {
            for (SearchTerm term : group) {
                String rendered = renderTerm(term, mode);
                if (rendered != null) {
                    joiner.add(rendered);
                }
            }
        }
        return joiner.toString();
    }

    /**
     * The alternatives that can match a document: those with a positive term. An alternative of negated
     * terms only matches nothing, so its exclusions must not reach the others.
     */
    private static List<List<SearchTerm>> alternatives(List<List<SearchTerm>> groups) {
        if (groups.size() < 2) {
            return groups;
        }
        List<List<SearchTerm>> matching = new ArrayList<>(groups.size());
        for (List<SearchTerm> group : groups) {
            if (group.stream().anyMatch(term -> !term.negated() && renderTerm(term, MatchMode.ANY) != null)) {
                matching.add(group);
            }
        }
        return matching;
    }

    /**
     * Rejects the alternatives one {@code $text} term list cannot stand for, see the class documentation.
     */
    private static void requireFlattenable(List<List<SearchTerm>> groups, MatchMode mode) {
        if (mode == MatchMode.ALL) {
            throw new UnsupportedSearchFeatureException(MONGODB_TEXT, "OR cannot be combined with a SearchAll query, as $text has no grouping");
        }
        Set<String> excluded = null;
        for (List<SearchTerm> group : groups) {
            Set<String> negated = new TreeSet<>();
            for (SearchTerm term : group) {
                if (term.phrase() && !term.negated()) {
                    throw new UnsupportedSearchFeatureException(MONGODB_TEXT,
                        "a quoted phrase cannot be one of several OR alternatives, as $text requires every phrase of the search string");
                }
                String rendered = renderTerm(term, mode);
                if (term.negated() && rendered != null) {
                    negated.add(rendered.toLowerCase(Locale.ROOT));
                }
            }
            if (excluded == null) {
                excluded = negated;
            } else if (!excluded.equals(negated)) {
                throw new UnsupportedSearchFeatureException(MONGODB_TEXT,
                    "the OR alternatives exclude different terms, and $text has no grouping to scope an exclusion to its alternative");
            }
        }
    }

    private static @Nullable String renderTerm(SearchTerm term, MatchMode mode) {
        String rendered;
        if (term.phrase() || mode == MatchMode.ALL) {
            rendered = quote(term.text());
        } else {
            // $text reads a quote as the start of a phrase, which every match must contain, so a word
            // with a quote inside it loses the quote to stay an optional term
            rendered = term.text().replace("\"", "");
            if (rendered.isEmpty()) {
                return null;
            }
        }
        return term.negated() ? "-" + rendered : rendered;
    }

    private static String quote(String text) {
        return "\"" + text.replace("\"", "") + "\"";
    }

    @Override
    @Nullable
    public String convertToPersistedValue(@Nullable String entityValue, ConversionContext context) {
        return render(entityValue, mode);
    }

    @Override
    @Nullable
    public String convertToEntityValue(@Nullable String persistedValue, ConversionContext context) {
        return persistedValue;
    }

    /**
     * {@link MatchMode#ANY} converter.
     */
    @Singleton
    public static final class Any extends MongoTextSearchConverter {
        public Any() {
            super(MatchMode.ANY);
        }
    }

    /**
     * {@link MatchMode#ALL} converter.
     */
    @Singleton
    public static final class All extends MongoTextSearchConverter {
        public All() {
            super(MatchMode.ALL);
        }
    }

    /**
     * {@link MatchMode#PHRASE} converter.
     */
    @Singleton
    public static final class Phrase extends MongoTextSearchConverter {
        public Phrase() {
            super(MatchMode.PHRASE);
        }
    }

    /**
     * {@link MatchMode#NATIVE} converter: the string is {@code $text} search syntax already.
     */
    @Singleton
    public static final class Native extends MongoTextSearchConverter {
        public Native() {
            super(MatchMode.NATIVE);
        }
    }
}
