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
package io.micronaut.data.graph.model.query.builder;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Translates a {@code LIKE} pattern into the regular expression Cypher matches with {@code =~}: {@code %} matches
 * any sequence of characters, {@code _} any single character, and everything else is matched literally. The escape
 * character is {@code \} unless the predicate declares another. Patterns bound as method arguments are converted at
 * bind time.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
@Singleton
public final class LikePatternConverter implements AttributeConverter<String, String> {

    /**
     * The escape character of a {@code LIKE} pattern that does not declare one.
     */
    public static final char DEFAULT_ESCAPE = '\\';

    private static final String REGEX_META_CHARACTERS = "\\.[]{}()<>*+-=!?^$|";

    @Override
    public @Nullable String convertToPersistedValue(@Nullable String entityValue, ConversionContext context) {
        return entityValue == null ? null : toRegex(entityValue, DEFAULT_ESCAPE);
    }

    @Override
    public @Nullable String convertToEntityValue(@Nullable String persistedValue, ConversionContext context) {
        return persistedValue;
    }

    /**
     * Translates a {@code LIKE} pattern into an anchored Java regular expression that matches in linear time. A pattern
     * such as {@code %a%a%a%b} would otherwise become {@code .*a.*a.*a.*b}, which backtracks polynomially on a value
     * that does not match. Each segment between two {@code %} is matched at its first occurrence, which is how
     * {@code LIKE} matches anyway, so the regular expression commits to it with an atomic group.
     *
     * @param pattern The pattern
     * @param escape  The escape character, or null if the pattern has none
     * @return The regular expression
     */
    public static String toRegex(String pattern, @Nullable Character escape) {
        return toRegex(pattern, escape, true);
    }

    /**
     * Translates a {@code LIKE} pattern into an anchored regular expression for engines without atomic groups, such as
     * that of PostgreSQL, which does not backtrack.
     *
     * @param pattern The pattern
     * @param escape  The escape character, or null if the pattern has none
     * @return The regular expression
     */
    public static String toPosixRegex(String pattern, @Nullable Character escape) {
        return toRegex(pattern, escape, false);
    }

    private static String toRegex(String pattern, @Nullable Character escape, boolean atomic) {
        List<String> segments = segments(pattern, escape);
        StringBuilder regex = new StringBuilder(pattern.length() + 8).append('^').append(segments.get(0));
        int last = segments.size() - 1;
        for (int i = 1; i < last; i++) {
            String segment = segments.get(i);
            if (segment.isEmpty()) {
                // Consecutive % match what one does
                continue;
            }
            if (atomic) {
                regex.append("(?>.*?").append(segment).append(')');
            } else {
                regex.append(".*").append(segment);
            }
        }
        if (last > 0) {
            regex.append(".*").append(segments.get(last));
        }
        return regex.append('$').toString();
    }

    /**
     * The segments of a pattern between its unescaped {@code %}, as regular expressions.
     */
    private static List<String> segments(String pattern, @Nullable Character escape) {
        List<String> segments = new ArrayList<>();
        StringBuilder segment = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (escape != null && c == escape && i + 1 < pattern.length()) {
                appendLiteral(segment, pattern.charAt(++i));
            } else if (c == '%') {
                segments.add(segment.toString());
                segment.setLength(0);
            } else if (c == '_') {
                segment.append('.');
            } else {
                appendLiteral(segment, c);
            }
        }
        segments.add(segment.toString());
        return segments;
    }

    private static void appendLiteral(StringBuilder regex, char c) {
        if (REGEX_META_CHARACTERS.indexOf(c) >= 0) {
            regex.append('\\');
        }
        regex.append(c);
    }
}
