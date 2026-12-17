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
import io.micronaut.data.model.search.SearchQueryParser;
import io.micronaut.data.model.search.SearchTerm;
import io.micronaut.data.model.search.UnsupportedSearchFeatureException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * Converts a search string in the portable grammar into PostgreSQL {@code tsquery} syntax for a
 * {@link MatchMode}, so the generated SQL can always use {@code to_tsquery(config, ?)}.
 *
 * <p>Lexemes are quoted, which makes any user input safe for {@code to_tsquery}; a quoted
 * multi-word lexeme becomes a phrase. Negated terms are joined with {@code & !}. A group made only
 * of negated terms is dropped, so a query such as {@code -spam} matches nothing. In
 * {@link MatchMode#PREFIX} mode every term, including each word of a quoted phrase, is matched as a
 * prefix, so the unterminated phrase {@code "micronaut da} typed so far finds "micronaut data".</p>
 *
 * @since 5.3.0
 */
@Internal
public abstract class PostgresTsQueryConverter implements TextSearchQueryConverter {

    // a lexeme and its negation: false for every document, whatever it contains
    private static final String MATCH_NOTHING = "'mn_no_match_0' & !'mn_no_match_0'";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /**
     * @param mode The match mode
     * @return The class name of the converter for the mode
     */
    public static String converterFor(MatchMode mode) {
        return switch (mode) {
            case ANY -> Any.class.getName();
            case ALL -> All.class.getName();
            case PHRASE -> Phrase.class.getName();
            case PREFIX -> Prefix.class.getName();
            case FUZZY -> FuzzyPositive.class.getName();
            case NATIVE -> Native.class.getName();
        };
    }

    /**
     * @param negated Whether the converter renders the negated terms
     * @return The class name of the converter rendering the terms of a fuzzy match as the
     * space-separated list {@code unnest(string_to_array(?, ' '))} splits
     */
    public static String fuzzyConverterFor(boolean negated) {
        return negated ? FuzzyNegated.class.getName() : FuzzyPositive.class.getName();
    }

    /**
     * Renders the terms of a fuzzy match as a space-separated list for {@code pg_trgm} word similarity;
     * phrases contribute their words and {@code OR} groups are flattened, as every term matches on its own.
     *
     * @param query The search string
     * @param negated Whether to render the negated terms instead of the positive ones
     * @return The terms, empty when there are none
     */
    public static String renderFuzzy(@Nullable String query, boolean negated) {
        List<List<SearchTerm>> groups = SearchQueryParser.parse(query);
        if (groups.size() > 1) {
            checkSameExclusions(groups);
        }
        StringJoiner terms = new StringJoiner(" ");
        Set<String> seenNegated = negated ? new LinkedHashSet<>() : null;
        for (List<SearchTerm> group : groups) {
            for (SearchTerm term : group) {
                if (term.negated() == negated) {
                    addWords(terms, term, seenNegated);
                }
            }
        }
        return terms.toString();
    }

    /** Fuzzy term lists have no grouping, so every OR alternative must exclude the same words. */
    private static void checkSameExclusions(List<List<SearchTerm>> groups) {
        Set<String> firstNegated = null;
        for (List<SearchTerm> group : groups) {
            Set<String> groupNegated = negatedWords(group);
            if (firstNegated == null) {
                firstNegated = groupNegated;
            } else if (!firstNegated.equals(groupNegated)) {
                throw new UnsupportedSearchFeatureException("PostgreSQL pg_trgm fuzzy search",
                    "the OR alternatives exclude different terms, and fuzzy term lists have no grouping to scope an exclusion to its alternative");
            }
        }
    }

    private static Set<String> negatedWords(List<SearchTerm> group) {
        Set<String> words = new LinkedHashSet<>();
        for (SearchTerm term : group) {
            if (term.negated()) {
                for (String word : WHITESPACE.split(term.text().trim())) {
                    if (!word.isEmpty()) {
                        words.add(word.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return words;
    }

    /** Adds the words of a term, each negated word once whatever its case. */
    private static void addWords(StringJoiner terms, SearchTerm term, @Nullable Set<String> seenNegated) {
        for (String word : WHITESPACE.split(term.text().trim())) {
            if (!word.isEmpty() && (seenNegated == null || seenNegated.add(word.toLowerCase(Locale.ROOT)))) {
                terms.add(word);
            }
        }
    }

    /**
     * Renders a search string as a {@code tsquery} for the mode.
     *
     * @param query The search string
     * @param mode The match mode
     * @return The {@code tsquery} source text
     */
    public static String render(@Nullable String query, MatchMode mode) {
        if (mode == MatchMode.NATIVE || mode == MatchMode.PHRASE) {
            return renderWhole(query, mode);
        }
        List<List<SearchTerm>> groups = SearchQueryParser.parse(query);
        StringJoiner disjunction = new StringJoiner(" | ");
        for (List<SearchTerm> group : groups) {
            String rendered = renderGroup(group, mode);
            if (rendered != null) {
                disjunction.add(groups.size() > 1 ? "(" + rendered + ")" : rendered);
            }
        }
        return disjunction.length() == 0 ? MATCH_NOTHING : disjunction.toString();
    }

    /** The modes that take the search string whole: native tsquery syntax, or one phrase. */
    private static String renderWhole(@Nullable String query, MatchMode mode) {
        if (mode == MatchMode.NATIVE) {
            // the caller wrote tsquery syntax
            return query == null || query.isBlank() ? MATCH_NOTHING : query;
        }
        String phrase = query == null ? "" : query.replace("\"", "").trim();
        return phrase.isEmpty() ? MATCH_NOTHING : quote(phrase);
    }

    @Nullable
    private static String renderGroup(List<SearchTerm> group, MatchMode mode) {
        StringJoiner positive = new StringJoiner(mode == MatchMode.ANY ? " | " : " & ");
        StringBuilder negative = new StringBuilder();
        for (SearchTerm term : group) {
            String lexeme = quote(term.text());
            if (mode == MatchMode.PREFIX) {
                // on a quoted phrase PostgreSQL applies the prefix flag to every lexeme of the phrase
                lexeme += ":*";
            }
            if (term.negated()) {
                negative.append(" & !").append(lexeme);
            } else {
                positive.add(lexeme);
            }
        }
        if (positive.length() == 0) {
            return null;
        }
        String result = positive.toString();
        if (!negative.isEmpty()) {
            boolean wrap = mode == MatchMode.ANY && group.stream().filter(t -> !t.negated()).count() > 1;
            result = (wrap ? "(" + result + ")" : result) + negative;
        }
        return result;
    }

    private static String quote(String lexeme) {
        // inside a quoted lexeme a backslash escapes the next character, so it is doubled like the quote
        return "'" + lexeme.replace("\\", "\\\\").replace("'", "''") + "'";
    }

    @Override
    @Nullable
    public String convertToPersistedValue(@Nullable String entityValue, ConversionContext context) {
        return render(entityValue, mode());
    }

    @Override
    @Nullable
    public String convertToEntityValue(@Nullable String persistedValue, ConversionContext context) {
        return persistedValue;
    }

    /**
     * @return The match mode this converter renders
     */
    protected abstract MatchMode mode();

    /**
     * The positive terms of a fuzzy match.
     */
    @Singleton
    public static final class FuzzyPositive extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.FUZZY;
        }

        @Override
        public String convertToPersistedValue(@Nullable String entityValue, ConversionContext context) {
            return renderFuzzy(entityValue, false);
        }
    }

    /**
     * The negated terms of a fuzzy match.
     */
    @Singleton
    public static final class FuzzyNegated extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.FUZZY;
        }

        @Override
        public String convertToPersistedValue(@Nullable String entityValue, ConversionContext context) {
            return renderFuzzy(entityValue, true);
        }
    }

    /**
     * {@link MatchMode#ANY} converter.
     */
    @Singleton
    public static final class Any extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.ANY;
        }
    }

    /**
     * {@link MatchMode#ALL} converter.
     */
    @Singleton
    public static final class All extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.ALL;
        }
    }

    /**
     * {@link MatchMode#PHRASE} converter.
     */
    @Singleton
    public static final class Phrase extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.PHRASE;
        }
    }

    /**
     * {@link MatchMode#NATIVE} converter: the string is {@code tsquery} syntax already.
     */
    @Singleton
    public static final class Native extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.NATIVE;
        }
    }

    /**
     * {@link MatchMode#PREFIX} converter.
     */
    @Singleton
    public static final class Prefix extends PostgresTsQueryConverter {
        @Override
        protected MatchMode mode() {
            return MatchMode.PREFIX;
        }
    }
}
