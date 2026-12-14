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
import io.micronaut.core.naming.NameUtils;
import io.micronaut.data.annotation.TypeRole;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.processor.visitors.MatchFailedException;
import io.micronaut.data.processor.visitors.MethodMatchContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates Python grammar tokens while retaining native property names for the shared query parser.
 *
 * @since 5.3.0
 */
@Internal
final class PythonMethodNameParser {

    private static final String ORDER_BY = "OrderBy";
    private static final String SORT_BY = "SortBy";
    private static final String RETURNING = "Returning";
    private static final String FOR_UPDATE = "ForUpdate";
    private static final String DISTINCT = "Distinct";
    private static final String FIRST = "First";
    private static final String TOP = "Top";
    private static final String IGNORE_CASE = "IgnoreCase";
    private static final List<Map.Entry<String, String>> KEYWORDS = keywords();
    private static final Set<String> PROPERTY_SUFFIXES = propertySuffixes();
    private static final Pattern LIMIT = Pattern.compile("^(top|first)_?(\\d+)(?=_|$)");
    private static final Set<String> ENTITY_OPERATIONS = Set.of("save", "persist", "store", "insert", "update", "modify");
    private static final Set<String> CLAUSES = Set.of("By", ORDER_BY, SORT_BY, RETURNING, FOR_UPDATE);
    private static final Set<String> HEADER_MODIFIERS = Set.of("All", "One", DISTINCT);
    private static final Set<String> AGGREGATES = Set.of("Max", "Min", "Sum", "Avg");

    private final MethodNameParser parser;
    private final String methodName;
    private final MethodMatchContext context;
    private final @Nullable PersistentEntity entity;
    private final StringBuilder normalized;
    private final List<MethodNameParser.Match> properties = new ArrayList<>();
    private final Set<QueryMatchId> required = new HashSet<>();
    private final boolean allowDescription;
    private final boolean supportsPredicate;
    private String remaining;
    private boolean forceProperty;
    private boolean structuralHeader;
    private boolean explicitHeaderProjection;
    private QueryMatchId clause = QueryMatchId.PROJECTION;
    private boolean expectProperty = true;
    private boolean orderDirection;
    private @Nullable StringBuilder propertySuffix;

    private PythonMethodNameParser(MethodNameParser parser, String methodName, MethodMatchContext context) {
        this.parser = parser;
        this.methodName = methodName;
        this.context = context;
        int separator = methodName.indexOf('_');
        String prefix = methodName.substring(0, separator);
        if (parser.tryMatch(prefix).stream().noneMatch(m -> m.id() == QueryMatchId.PREFIX && m.part().equals(prefix))) {
            throw unsupported(methodName);
        }
        forceProperty = methodName.startsWith("__", separator);
        remaining = consume(methodName, separator, methodName);
        entity = context.hasRootEntity() ? context.getRootEntity() : null;
        normalized = new StringBuilder(prefix);
        allowDescription = ENTITY_OPERATIONS.contains(prefix);
        supportsPredicate = allowDescription && parser.tryMatch(prefix + "ByDescription").stream()
            .anyMatch(match -> match.id() == QueryMatchId.PREDICATE);
    }

    static List<MethodNameParser.Match> parse(MethodNameParser parser, String methodName, MethodMatchContext context) {
        return new PythonMethodNameParser(parser, methodName, context).parse();
    }

    private List<MethodNameParser.Match> parse() {
        while (!remaining.isEmpty()) {
            parseNext();
        }
        validatePropertySuffix();
        List<MethodNameParser.Match> matches = parser.tryMatch(normalized.toString(), unmatched -> {
            if (!unmatched.isEmpty() && !allowDescription) {
                throw unsupported(methodName);
            }
        });
        for (QueryMatchId id : required) {
            if (matches.stream().noneMatch(m -> m.id() == id)) {
                throw unsupported(methodName);
            }
        }
        matches.addAll(properties);
        return matches;
    }

    private void parseNext() {
        Map.Entry<String, String> keyword = keyword(remaining);
        if (parseProperty(keyword) || parseTypeDescription(keyword) || parseEntityDescription(keyword) || parseLimit()) {
            return;
        }
        if (keyword == null) {
            parseDescription();
        } else {
            parseKeyword(keyword);
        }
    }

    private boolean parseProperty(Map.@Nullable Entry<String, String> keyword) {
        PropertyToken property = expectProperty && entity != null ? property(entity, remaining) : null;
        if (forceProperty && property == null) {
            throw unsupported(methodName);
        }
        if (entity == null || property == null || headerKeyword(keyword, property.text())) {
            return false;
        }
        String alias = alias(entity, properties);
        normalized.append(alias);
        properties.add(new MethodNameParser.Match(new Property(property.path()), alias));
        remaining = consume(remaining, property.text().length(), methodName);
        expectProperty = false;
        orderDirection = false;
        forceProperty = false;
        explicitHeaderProjection = false;
        propertySuffix = clause == QueryMatchId.PREDICATE ? new StringBuilder() : null;
        return true;
    }

    private boolean headerKeyword(Map.@Nullable Entry<String, String> keyword, String text) {
        if (clause != QueryMatchId.PROJECTION || forceProperty || explicitHeaderProjection) {
            return false;
        }
        // A header must not swallow a structural clause and drop a filter.
        // An exact limit such as `top3` or `top_3` stays structural beside a native property of that name or a
        // shorter one such as `top`; `find__top3` selects it.
        Matcher limit = LIMIT.matcher(remaining);
        if (limit.find() && (limit.end() >= text.length() || spansClause(text))) {
            return true;
        }
        if (keyword == null) {
            return false;
        }
        String token = keyword.getValue();
        boolean modifier = HEADER_MODIFIERS.contains(token) || AGGREGATES.contains(token)
            || token.equals(FIRST) || token.equals(TOP);
        // A property named exactly like a header modifier keeps `find_all` or `find_first_by_x` structural;
        // `find__all` selects the property.
        boolean bareModifier = (HEADER_MODIFIERS.contains(token) || token.equals(FIRST)) && text.equals(keyword.getKey());
        return CLAUSES.contains(token) || bareModifier || (modifier && spansClause(text));
    }

    private boolean parseLimit() {
        Matcher limit = LIMIT.matcher(remaining);
        if (clause != QueryMatchId.PROJECTION || !expectProperty || !limit.find()) {
            return false;
        }
        normalized.append(NameUtils.capitalize(limit.group(1))).append(limit.group(2));
        required.add(QueryMatchId.LIMIT);
        structuralHeader = true;
        explicitHeaderProjection = remaining.startsWith("__", limit.end());
        remaining = consume(remaining, limit.end(), methodName);
        return true;
    }

    private boolean parseTypeDescription(Map.@Nullable Entry<String, String> keyword) {
        if (clause != QueryMatchId.PROJECTION) {
            return false;
        }
        return parseTypeDescription(context.getReturnType().getSimpleName(), keyword)
            || (allowDescription && entity != null && parseTypeDescription(entity.getSimpleName(), keyword));
    }

    private boolean parseTypeDescription(String typeName, Map.@Nullable Entry<String, String> keyword) {
        String pythonType = NameUtils.underscoreSeparate(typeName).toLowerCase(Locale.ROOT);
        if ((!remaining.equals(pythonType) && !remaining.startsWith(pythonType + "_"))
            || spansClause(pythonType) || headerKeyword(keyword, pythonType)) {
            return false;
        }
        normalized.append(typeName);
        remaining = consume(remaining, pythonType.length(), methodName);
        expectProperty = false;
        return true;
    }

    private void parseDescription() {
        if (clause != QueryMatchId.PROJECTION || !allowDescription) {
            throw unsupported(methodName);
        }
        // Entity operation suffixes are descriptive, not filters, in the existing grammar.
        int end = remaining.indexOf('_');
        if (end < 0) {
            end = remaining.length();
        }
        normalized.append("Description");
        remaining = consume(remaining, end, methodName);
    }

    private boolean parseEntityDescription(Map.@Nullable Entry<String, String> keyword) {
        if (!allowDescription || clause != QueryMatchId.PROJECTION || entityHeaderKeyword(keyword)) {
            return false;
        }
        parseDescription();
        return true;
    }

    private boolean entityHeaderKeyword(Map.@Nullable Entry<String, String> keyword) {
        if (keyword == null) {
            return false;
        }
        String token = keyword.getValue();
        return token.equals("All") || token.equals("One") || token.equals(RETURNING)
            || (token.equals("By") && supportsPredicate);
    }

    private void parseKeyword(Map.Entry<String, String> keyword) {
        String token = keyword.getValue();
        validateKeyword(token, keyword.getKey().length());
        parsePropertySuffix(token);
        if (clause == QueryMatchId.PROJECTION && (HEADER_MODIFIERS.contains(token)
            || AGGREGATES.contains(token) || token.equals(FIRST))) {
            structuralHeader = true;
            explicitHeaderProjection = remaining.startsWith("__", keyword.getKey().length());
        }
        normalized.append(token);
        updateClause(token);
        expectProperty = CLAUSES.contains(token) || HEADER_MODIFIERS.contains(token)
            || AGGREGATES.contains(token) || token.equals("And") || token.equals("Or") || token.equals(FIRST);
        remaining = consume(remaining, keyword.getKey().length(), methodName);
        if (remaining.isEmpty() && incomplete(token)) {
            throw unsupported(methodName);
        }
    }

    private void validateKeyword(String token, int length) {
        if ((clause != QueryMatchId.PROJECTION || !allowDescription) && misplaced(token, clause, expectProperty)) {
            throw unsupported(methodName);
        }
        if (token.equals(FOR_UPDATE) && remaining.length() != length) {
            throw unsupported(methodName);
        }
    }

    private void parsePropertySuffix(String token) {
        if (clause != QueryMatchId.PREDICATE) {
            return;
        }
        if (token.equals("Not") || token.equals(IGNORE_CASE)
            || (Restrictions.PROPERTY_RESTRICTIONS_MAP.containsKey(token) && !standaloneRestriction(token, clause, expectProperty))) {
            if (propertySuffix == null) {
                throw unsupported(methodName);
            }
            propertySuffix.append(token);
        } else {
            validatePropertySuffix();
            propertySuffix = null;
        }
    }

    private void validatePropertySuffix() {
        if (propertySuffix != null && !PROPERTY_SUFFIXES.contains(propertySuffix.toString())) {
            throw unsupported(methodName);
        }
    }

    private void updateClause(String token) {
        switch (token) {
            case "By" -> requireClause(QueryMatchId.PREDICATE);
            case ORDER_BY, SORT_BY -> requireClause(QueryMatchId.ORDER);
            case RETURNING -> requireClause(QueryMatchId.RETURNING);
            case FOR_UPDATE -> requireClause(QueryMatchId.FOR_UPDATE);
            case "Asc", "Desc" -> {
                if (orderDirection) {
                    throw unsupported(methodName);
                }
                orderDirection = true;
            }
            case DISTINCT -> required.add(QueryMatchId.DISTINCT);
            case FIRST -> required.add(QueryMatchId.FIRST);
            default -> {
                // Other tokens do not change the clause or required matches.
            }
        }
    }

    private void requireClause(QueryMatchId id) {
        required.add(id);
        clause = id;
    }

    private static boolean incomplete(String token) {
        return token.equals("And") || token.equals("Or") || token.equals("By")
            || token.equals(ORDER_BY) || token.equals(SORT_BY) || AGGREGATES.contains(token);
    }

    private static boolean misplaced(String token, QueryMatchId clause, boolean expectProperty) {
        boolean header = clause == QueryMatchId.PROJECTION;
        return switch (token) {
            case "All", "One", TOP, FIRST, DISTINCT, "Max", "Min", "Sum", "Avg" -> !header || !expectProperty;
            case "Asc", "Desc" -> clause != QueryMatchId.ORDER || expectProperty;
            case "And" -> expectProperty;
            case "Or" -> clause != QueryMatchId.PREDICATE || expectProperty;
            case "By" -> !header;
            case ORDER_BY, SORT_BY, RETURNING -> !header && (clause != QueryMatchId.PREDICATE || expectProperty);
            case FOR_UPDATE -> !header && ((clause != QueryMatchId.PREDICATE && clause != QueryMatchId.ORDER) || expectProperty);
            case "Not", IGNORE_CASE -> clause != QueryMatchId.PREDICATE || expectProperty;
            default -> {
                if (standaloneRestriction(token, clause, expectProperty)) {
                    yield false;
                }
                yield Restrictions.PROPERTY_RESTRICTIONS_MAP.containsKey(token)
                    ? clause != QueryMatchId.PREDICATE || expectProperty
                    : Restrictions.RESTRICTIONS_MAP.containsKey(token) && (clause != QueryMatchId.PREDICATE || !expectProperty);
            }
        };
    }

    /**
     * A restriction without a property, such as {@code find_by_search}, in place of a property. Its name may also
     * be a property restriction, such as {@code find_by_title_search}.
     */
    private static boolean standaloneRestriction(String token, QueryMatchId clause, boolean expectProperty) {
        return clause == QueryMatchId.PREDICATE && expectProperty && Restrictions.RESTRICTIONS_MAP.containsKey(token);
    }

    private static Set<String> propertySuffixes() {
        Set<String> suffixes = new HashSet<>(Set.of("", "Not", IGNORE_CASE, "NotIgnoreCase"));
        for (String restriction : Restrictions.PROPERTY_RESTRICTIONS_MAP.keySet()) {
            suffixes.add(restriction);
            suffixes.add("Not" + restriction);
            if (restriction.endsWith(IGNORE_CASE)) {
                String base = restriction.substring(0, restriction.length() - IGNORE_CASE.length());
                suffixes.add(IGNORE_CASE + base);
                suffixes.add("NotIgnoreCase" + base);
            }
        }
        return Set.copyOf(suffixes);
    }

    private static boolean spansClause(String property) {
        return spansClause(property, true);
    }

    private static boolean spansClause(String property, boolean includeIncompleteClause) {
        return KEYWORDS.stream().anyMatch(keyword -> CLAUSES.contains(keyword.getValue())
            && (property.contains("_" + keyword.getKey() + "_")
                || ((includeIncompleteClause || keyword.getValue().equals(FOR_UPDATE)) && property.endsWith("_" + keyword.getKey()))));
    }

    static MatchFailedException unsupported(String methodName) {
        return new MatchFailedException("Unsupported Python snake_case derived query '" + methodName
            + "'. Use an existing property or association path and a supported derived-query operator; "
            + "use '__' to separate an ambiguous property name from grammar tokens.");
    }

    private static String consume(String input, int length, String methodName) {
        if (length == input.length()) {
            return "";
        }
        int next = length + (input.startsWith("__", length) ? 2 : 1);
        if (input.charAt(length) != '_' || next >= input.length() || input.charAt(next) == '_') {
            throw unsupported(methodName);
        }
        return input.substring(next);
    }

    @Nullable
    private PropertyToken property(PersistentEntity entity, String input) {
        for (int end = input.length(); end > 0; end--) {
            int resolved = propertyEnd(entity, input, end);
            if (resolved < 0 || absorbsClause(input, resolved)) {
                continue;
            }
            String candidate = input.substring(0, resolved);
            return new PropertyToken(candidate, Objects.requireNonNull(path(entity, candidate)));
        }
        return null;
    }

    /**
     * Whether the candidate ending at {@code end} would let a structural or update header absorb the By clause and
     * drop the filter, including a trailing {@code _by} such as a native {@code status_by} when a filter, not another
     * clause or projection, follows.
     */
    private boolean absorbsClause(String input, int end) {
        return (structuralHeader || supportsPredicate) && clause == QueryMatchId.PROJECTION && !forceProperty
            && !explicitHeaderProjection && !input.startsWith("__", end)
            && spansClause(input.substring(0, end), end < input.length() && !continuesHeader(input.substring(end + 1)));
    }

    /**
     * Whether the rest of a header after a candidate is a clause, such as {@code by_code}, or another projection,
     * such as {@code and_age}, rather than a filter property such as {@code for_update_flag}. Only query headers
     * project several properties, so an entity operation such as {@code update_status_by_and_code} keeps
     * {@code and_code} out of its header. A clause whose own remainder starts with a property, such as
     * {@code by_code} beside a native {@code by} field, still continues the header.
     */
    private boolean continuesHeader(String input) {
        Map.Entry<String, String> keyword = keyword(input);
        if (keyword == null) {
            return false;
        }
        String token = keyword.getValue();
        if (!continuation(token)) {
            return false;
        }
        return !startsWithProperty(input) || completesClause(token, input.substring(keyword.getKey().length()));
    }

    /**
     * Whether the header of this operation can continue with the token: a query header continues with any clause or
     * another projection, an entity operation header such as {@code update_status_by} only with the clauses its
     * matcher supports, so {@code update_status_by_for_update} keeps {@code for_update} as its filter.
     */
    private boolean continuation(String token) {
        if (!allowDescription) {
            return CLAUSES.contains(token) || token.equals("And");
        }
        return token.equals(RETURNING) || (token.equals("By") && supportsPredicate);
    }

    /**
     * Whether the text after a clause keyword completes it: nothing after {@code for_update}, a property after any
     * other clause or projection separator, or a restriction without a property such as {@code ids} after
     * {@code by}.
     */
    private boolean completesClause(String token, String rest) {
        if (token.equals(FOR_UPDATE)) {
            return rest.isEmpty();
        }
        int start = 0;
        while (start < rest.length() && rest.charAt(start) == '_') {
            start++;
        }
        if (start == 0 || start > 2) {
            return false;
        }
        String next = rest.substring(start);
        return startsWithProperty(next) || (token.equals("By") && startsWithStandaloneRestriction(next));
    }

    /**
     * Whether the text starts with a restriction that takes no property, such as {@code ids} in {@code by_ids}, that
     * ends the name or is followed by a connector or clause, unlike the start of a property such as {@code ids_flag}.
     */
    private boolean startsWithStandaloneRestriction(String input) {
        Map.Entry<String, String> keyword = keyword(input);
        if (keyword == null || !Restrictions.RESTRICTIONS_MAP.containsKey(keyword.getValue())) {
            return false;
        }
        String rest = input.substring(keyword.getKey().length());
        if (rest.isEmpty()) {
            return true;
        }
        String next = afterSeparator(rest);
        return next != null && continuesPredicate(next);
    }

    /**
     * Whether a filter can go on with the text: a connector or a clause this operation supports, followed by what
     * that keyword needs, unlike an embedded path such as {@code by_ids__sort_by} in an update.
     */
    private boolean continuesPredicate(String input) {
        Map.Entry<String, String> keyword = keyword(input);
        if (keyword == null) {
            return false;
        }
        String token = keyword.getValue();
        boolean connector = token.equals("And") || token.equals("Or");
        boolean supported = connector || (allowDescription ? token.equals(RETURNING)
            : (CLAUSES.contains(token) && !token.equals("By")));
        if (!supported) {
            return false;
        }
        String rest = input.substring(keyword.getKey().length());
        if (rest.isEmpty()) {
            return !incomplete(token);
        }
        if (token.equals(FOR_UPDATE)) {
            return false;
        }
        String next = afterSeparator(rest);
        if (next == null) {
            return false;
        }
        if (token.equals(RETURNING)) {
            return projection(next);
        }
        if (connector) {
            return predicate(next) || startsWithStandaloneRestriction(next);
        }
        return startsWithProperty(next);
    }

    /**
     * Whether the whole text is a filter: a property with any operator suffixes, then the end of the name or a
     * connector or clause that continues it, unlike {@code status_text} when only {@code status} is a property.
     */
    private boolean predicate(String input) {
        if (entity == null) {
            return false;
        }
        for (int end = input.length(); end > 0; end--) {
            int resolved = propertyEnd(entity, input, end);
            if (resolved > 0 && predicateTail(input.substring(resolved))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the text after a filter property is empty, or a supported operator suffix such as {@code not_like}
     * followed by the end of the name or a connector or clause that continues the filter, unlike {@code like_like}.
     */
    private boolean predicateTail(String tail) {
        if (tail.isEmpty()) {
            return true;
        }
        StringBuilder suffix = new StringBuilder();
        String next = afterSeparator(tail);
        while (next != null) {
            Map.Entry<String, String> keyword = keyword(next);
            if (keyword == null || !propertySuffix(keyword.getValue())) {
                return PROPERTY_SUFFIXES.contains(suffix.toString()) && continuesPredicate(next);
            }
            suffix.append(keyword.getValue());
            String rest = next.substring(keyword.getKey().length());
            if (rest.isEmpty()) {
                return PROPERTY_SUFFIXES.contains(suffix.toString());
            }
            next = afterSeparator(rest);
        }
        return false;
    }

    private static boolean propertySuffix(String token) {
        return token.equals("Not") || token.equals(IGNORE_CASE) || Restrictions.PROPERTY_RESTRICTIONS_MAP.containsKey(token);
    }

    /**
     * Whether the whole text is a returning projection: properties joined by {@code and}, or a single property for
     * an entity operation such as an update, unlike {@code status_text} when only {@code status} is a property.
     */
    private boolean projection(String input) {
        if (entity == null) {
            return false;
        }
        for (int end = input.length(); end > 0; end--) {
            int resolved = propertyEnd(entity, input, end);
            if (resolved < 0) {
                continue;
            }
            // An entity operation such as an update returns a single property.
            if (resolved == input.length() || (!allowDescription && continuesProjection(input.substring(resolved)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the text after a projected property is {@code and} followed by the rest of a projection.
     */
    private boolean continuesProjection(String rest) {
        String next = afterSeparator(rest);
        if (next == null) {
            return false;
        }
        Map.Entry<String, String> keyword = keyword(next);
        if (keyword == null || !keyword.getValue().equals("And")) {
            return false;
        }
        String property = afterSeparator(next.substring(keyword.getKey().length()));
        return property != null && projection(property);
    }

    /**
     * The text after a leading {@code _} or {@code __} separator, or null without one.
     */
    @Nullable
    private static String afterSeparator(String input) {
        if (input.isEmpty() || input.charAt(0) != '_') {
            return null;
        }
        String next = input.substring(input.startsWith("__") ? 2 : 1);
        return next.isEmpty() ? null : next;
    }

    private boolean startsWithProperty(String input) {
        if (entity == null) {
            return false;
        }
        for (int end = input.length(); end > 0; end--) {
            if (propertyEnd(entity, input, end) > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * The end of the property that the text up to a boundary names, or -1 when it names none. Before a {@code __}
     * the name up to the boundary comes first; when it does not resolve, a property with a trailing underscore such
     * as {@code class_} takes the first underscore, so {@code class__in_list} still filters {@code class_}.
     */
    private static int propertyEnd(PersistentEntity entity, String input, int end) {
        if (!propertyBoundary(input, end)) {
            return -1;
        }
        if (path(entity, input.substring(0, end)) != null) {
            return end;
        }
        int trailing = end + 1;
        if (input.startsWith("__", end) && !input.startsWith("___", end) && path(entity, input.substring(0, trailing)) != null) {
            return trailing;
        }
        return -1;
    }

    private static boolean propertyBoundary(String input, int end) {
        return end == input.length()
            || (input.charAt(end) == '_' && (input.charAt(end - 1) != '_' || input.startsWith("__", end)));
    }

    @Nullable
    static String path(PersistentEntity entity, String input) {
        int explicit = input.indexOf("__");
        if (explicit >= 0) {
            return explicitPath(entity, input, explicit);
        }
        if (entity.getPropertyByName(input) != null) {
            return input;
        }
        if (TypeRole.ID.equals(input) && (entity.hasIdentity() || entity.hasCompositeIdentity())) {
            return entity.hasIdentity() ? entity.getIdentity().getName() : input;
        }
        for (int end = input.lastIndexOf('_'); end > 0; end = input.lastIndexOf('_', end - 1)) {
            String nested = associationPath(entity, input.substring(0, end), input.substring(end + 1));
            if (nested != null) {
                return nested;
            }
        }
        try {
            return PersistentEntityUtils.getPersistentPropertyPath(entity, input).orElse(null);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * The path of a name with an explicit {@code __} traversal, such as {@code tracking__code}, starting at the first
     * {@code __} at {@code explicit}.
     */
    @Nullable
    private static String explicitPath(PersistentEntity entity, String input, int explicit) {
        String association = associationPath(entity, input.substring(0, explicit), input.substring(explicit + 2));
        if (association == null && input.startsWith("___", explicit)) {
            // An association with a trailing underscore, such as `class_` in `class___name`
            association = associationPath(entity, input.substring(0, explicit + 1), input.substring(explicit + 3));
        }
        if (association != null) {
            return association;
        }
        // A native property such as `tracking__code` when there is no `tracking` association
        return entity.getPropertyByName(input) != null ? input : null;
    }

    @Nullable
    private static String associationPath(PersistentEntity entity, String propertyName, String nestedName) {
        PersistentProperty property = entity.getPropertyByName(propertyName);
        if (property instanceof Association association) {
            String nested = path(association.getAssociatedEntity(), nestedName);
            return nested == null ? null : property.getName() + "." + nested;
        }
        return null;
    }

    private static String alias(PersistentEntity entity, List<MethodNameParser.Match> properties) {
        int index = properties.size();
        String candidate;
        do {
            candidate = "PythonProperty" + index++;
        } while (path(entity, candidate) != null || aggregateCollision(entity, candidate) || hasAlias(properties, candidate)
            || prefixCollision(entity, candidate));
        return candidate;
    }

    /**
     * Whether the alias followed by a restriction suffix, such as {@code PythonProperty0Like}, would name a property:
     * one that starts with the alias, or a path such as an embedded {@code python.property0Like}.
     */
    private static boolean prefixCollision(PersistentEntity entity, String alias) {
        String decapitalized = Objects.requireNonNull(NameUtils.decapitalize(alias));
        List<PersistentProperty> candidates = new ArrayList<>(entity.getPersistentProperties());
        if (entity.hasIdentity()) {
            candidates.add(entity.getIdentity());
        }
        return candidates.stream().map(PersistentProperty::getName)
            .anyMatch(name -> name.startsWith(alias) || name.startsWith(decapitalized))
            || PROPERTY_SUFFIXES.stream().anyMatch(suffix -> resolvesPath(entity, decapitalized + suffix));
    }

    private static boolean resolvesPath(PersistentEntity entity, String path) {
        try {
            return PersistentEntityUtils.getPersistentPropertyPath(entity, path).isPresent();
        } catch (IllegalArgumentException _) {
            return false;
        }
    }

    private static boolean hasAlias(List<MethodNameParser.Match> properties, String alias) {
        return properties.stream().anyMatch(property -> property.part().equals(alias));
    }

    private static boolean aggregateCollision(PersistentEntity entity, String alias) {
        return AGGREGATES.stream().anyMatch(prefix -> path(entity, prefix + alias) != null);
    }

    private static Map.@Nullable Entry<String, String> keyword(String input) {
        return KEYWORDS.stream().filter(e -> input.equals(e.getKey()) || input.startsWith(e.getKey() + "_"))
            .findFirst().orElse(null);
    }

    private static List<Map.Entry<String, String>> keywords() {
        Map<String, String> keywords = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(Restrictions.PROPERTY_RESTRICTIONS_MAP.keySet());
        names.addAll(Restrictions.RESTRICTIONS_MAP.keySet());
        names.addAll(List.of("All", "One", TOP, FIRST, DISTINCT, "By", ORDER_BY, SORT_BY, RETURNING, FOR_UPDATE,
            "And", "Or", "Not", IGNORE_CASE, "Asc", "Desc", "Max", "Min", "Sum", "Avg"));
        for (String name : names) {
            keywords.put(NameUtils.underscoreSeparate(name).toLowerCase(Locale.ROOT), name);
        }
        return keywords.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed()).toList();
    }

    record Property(String path) implements MethodNameParser.MatchId {
    }

    private record PropertyToken(String text, String path) {
    }
}
