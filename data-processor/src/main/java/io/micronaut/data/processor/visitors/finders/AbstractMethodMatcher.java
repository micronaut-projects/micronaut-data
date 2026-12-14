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
package io.micronaut.data.processor.visitors.finders;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.processor.visitors.MatchFailedException;
import io.micronaut.data.processor.visitors.MethodMatchContext;
import io.micronaut.inject.visitor.VisitorContext;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The method matcher that is using {@link MethodNameParser}.
 *
 * @author Denis Stepanov
 * @since 4.2.0
 */
@Internal
public abstract class AbstractMethodMatcher implements MethodMatcher {

    protected static final String[] ALL = {"All"};
    protected static final String[] ALL_OR_ONE = {"All", "One"};
    protected static final String[] TOP_OR_FIRST = {"Top", "First"};
    protected static final String FIRST = "First";
    protected static final String[] ORDER_VARIATIONS = {"OrderBy", "SortBy"};
    protected static final String BY = "By";
    protected static final String DISTINCT = "Distinct";
    protected static final String FOR_UPDATE = "ForUpdate";
    protected static final String RETURNING = "Returning";

    private static final Pattern PYTHON_QUERY_PREFIX = Pattern.compile("^([a-z][^A-Z_]*)_");

    private final MethodNameParser parser;

    public AbstractMethodMatcher(MethodNameParser parser) {
        this.parser = parser;
    }

    @Override
    @Nullable
    public MethodMatch match(MethodMatchContext matchContext) {
        String methodName = matchContext.getMethodElement().getName();
        boolean python = matchContext.getVisitorContext().getLanguage() == VisitorContext.Language.PYTHON;
        if (python) {
            Matcher prefix = PYTHON_QUERY_PREFIX.matcher(methodName);
            if (prefix.find()) {
                // Only validate names belonging to this matcher; explicit operation annotations may use arbitrary names.
                String stem = prefix.group(1);
                if (parser.tryMatch(stem).isEmpty()) {
                    return null;
                }
                if (!exactPrefix(stem) && !supportsPredicate(stem)) {
                    // A matcher without a By predicate, such as save in `savebook_by_author`, treats the rest of the
                    // name as descriptive.
                    return match(matchContext, parser.tryMatch(methodName));
                }
                return match(matchContext, PythonMethodNameParser.parse(parser, methodName, matchContext));
            }
        }
        List<MethodNameParser.Match> matches = parser.tryMatch(methodName, unmatched -> {
            if (python && unmatched.contains("_by_")) {
                throw PythonMethodNameParser.unsupported(methodName);
            }
        });
        if (matches.isEmpty()) {
            return null;
        }
        return match(matchContext, matches);
    }

    private boolean exactPrefix(String stem) {
        return parser.tryMatch(stem).stream().anyMatch(m -> m.id() == QueryMatchId.PREFIX && m.part().equals(stem));
    }

    private boolean supportsPredicate(String stem) {
        try {
            return parser.tryMatch(stem + "ByProperty").stream().anyMatch(m -> m.id() == QueryMatchId.PREDICATE);
        } catch (MatchFailedException _) {
            // A matcher that fails on the rest of the name, such as upsert, has no By predicate.
            return false;
        }
    }

    /**
     * Matched the method.
     *
     * @param matchContext The match context
     * @param matches      The matches
     * @return The method match
     */
    @Nullable
    protected abstract MethodMatch match(MethodMatchContext matchContext, List<MethodNameParser.Match> matches);

}
