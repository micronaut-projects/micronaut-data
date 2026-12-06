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
import io.micronaut.data.graph.model.query.PathQueryDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The SQL statements that run Cypher on Apache AGE, built when repositories are compiled: a call to {@code cypher()}
 * whose result columns are named after the columns the Cypher query returns. The graph name is the token
 * {@link #GRAPH_TOKEN}, replaced with the configured graph when the statement runs.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class AgeStatements {

    /**
     * Stands for the graph name in a statement until it runs.
     */
    public static final String GRAPH_TOKEN = "$__graph";

    private static final String CYPHER_CALL = "SELECT * FROM ag_catalog.cypher('";
    private static final String GRAPH_END = "', ";
    /**
     * The parameters that the runtime replaces in a query before it runs, which are not parameters of the query.
     */
    private static final List<String> RUNTIME_TOKENS = List.of(
        PathQueryDefinition.PATH_LIMIT_TOKEN,
        PathQueryDefinition.MAX_PATH_DEPTH_TOKEN,
        PathQueryDefinition.PATH_LEFT_TOKEN,
        PathQueryDefinition.PATH_RIGHT_TOKEN
    );
    private static final Pattern ALIAS = Pattern.compile("(?is)^(.*\\S)\\s+AS\\s+(`[^`]+`|[A-Za-z_][A-Za-z0-9_]*)$");
    private static final Pattern PARAMETER = Pattern.compile("\\$([A-Za-z_][A-Za-z0-9_]*)");
    /**
     * The length of a PostgreSQL name in bytes, each of which is a character of a valid graph name.
     */
    private static final int MAX_NAME_LENGTH = 63;
    private static final Pattern GRAPH_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> RESERVED_SCHEMAS = Set.of("public", "ag_catalog", "information_schema");
    private static final String DOLLAR_QUOTE = "$$";
    private static final String TAGGED_QUOTE = "cypher";
    private static final String DISTINCT = "DISTINCT";
    private static final String RESULT_COLUMN = "result";
    private static final String COLUMNS_START = ") AS (";
    private static final Pattern COLUMN = Pattern.compile("(\"(?:[^\"]|\"\")*+\") ag_catalog\\.agtype");

    private AgeStatements() {
    }

    /**
     * Wraps a Cypher query in a call to {@code cypher()}. The statement takes the parameter map as its single SQL
     * parameter when the query refers to parameters. The query is quoted with {@code $$}, or with a tagged dollar
     * quote such as {@code $cypher$} when it contains {@code $$}, in a string literal for example. A semicolon that
     * ends the query is left out, as {@code cypher()} runs a single query.
     *
     * @param cypher The Cypher query
     * @return The SQL statement
     * @throws IllegalArgumentException if Apache AGE cannot run the query
     */
    public static String wrap(String cypher) {
        String query = withoutFinalSemicolon(cypher);
        String quote = dollarQuote(query);
        List<String> columns = returnColumns(query);
        StringBuilder sql = new StringBuilder(CYPHER_CALL)
            .append(GRAPH_TOKEN).append(GRAPH_END).append(quote).append(' ').append(query).append(' ').append(quote);
        if (hasParameters(query)) {
            sql.append(", ?");
        }
        sql.append(COLUMNS_START);
        if (columns.isEmpty()) {
            columns = List.of(RESULT_COLUMN);
        }
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append('"').append(columns.get(i).replace("\"", "\"\"")).append("\" ag_catalog.agtype");
        }
        return sql.append(')').toString();
    }

    /**
     * Selects the result columns of a statement as JSON text, with the cast from {@code agtype} to {@code json} of
     * Apache AGE 1.6 and later. That cast refuses a scalar such as an integer, so each value is cast inside a list of
     * one, and taken out again. The columns keep their names. A statement that is not a call to {@code cypher()} is
     * returned as it is.
     *
     * @param statement A statement built by {@link #wrap(String)}, with its graph and parameter marker in place
     * @return The statement selecting JSON text
     */
    public static String readingJson(String statement) {
        int end = cypherEnd(statement);
        int columnsStart = end < 0 ? -1 : statement.lastIndexOf(COLUMNS_START);
        if (columnsStart < end || !statement.endsWith(")")) {
            return statement;
        }
        Matcher column = COLUMN.matcher(statement.substring(columnsStart + COLUMNS_START.length(), statement.length() - 1));
        StringBuilder sql = new StringBuilder("SELECT ");
        boolean first = true;
        while (column.find()) {
            if (!first) {
                sql.append(", ");
            }
            first = false;
            String name = column.group(1);
            sql.append("(ag_catalog.agtype_to_json(ag_catalog.agtype_build_list(r.").append(name).append(")) -> 0)::text AS ").append(name);
        }
        return first ? statement : sql.append(" FROM (").append(statement).append(") AS r").toString();
    }

    /**
     * @param statement A statement built by {@link #wrap(String)}
     * @return Whether the statement takes the parameter map
     */
    public static boolean takesParameters(String statement) {
        return parameterMarker(statement) >= 0;
    }

    /**
     * The offset of the {@code ?} that stands for the parameter map in a statement, which a driver with other
     * parameter markers replaces.
     *
     * @param statement A statement built by {@link #wrap(String)}
     * @return The offset, or -1 if the statement takes no parameters
     */
    public static int parameterMarker(String statement) {
        int end = cypherEnd(statement);
        if (end < 0) {
            return -1;
        }
        int marker = end + 1 + quote(statement).length() + 2;
        return statement.startsWith(", ?)", marker - 2) ? marker : -1;
    }

    /**
     * @param statement A statement built by {@link #wrap(String)}
     * @return The offset of the Cypher query in the statement, or -1 if it is not a statement
     */
    public static int cypherStart(String statement) {
        int quoteStart = quoteStart(statement);
        return quoteStart < 0 ? -1 : quoteStart + quote(statement).length() + 1;
    }

    /**
     * @param statement A statement built by {@link #wrap(String)}
     * @return The offset just after the Cypher query in the statement, or -1 if it is not a statement
     */
    public static int cypherEnd(String statement) {
        return quoteStart(statement) < 0 ? -1 : statement.lastIndexOf(" " + quote(statement));
    }

    /**
     * The offset of the dollar quote that opens the Cypher query of a statement: the graph name before it, the token
     * or a validated name, holds no quote.
     */
    private static int quoteStart(String statement) {
        if (!statement.startsWith(CYPHER_CALL)) {
            return -1;
        }
        int graphEnd = statement.indexOf(GRAPH_END, CYPHER_CALL.length());
        int quoteStart = graphEnd + GRAPH_END.length();
        return graphEnd < 0 || !statement.startsWith("$", quoteStart) ? -1 : quoteStart;
    }

    /**
     * The dollar quote of the Cypher query of a statement, such as {@code $$}.
     */
    private static String quote(String statement) {
        int start = quoteStart(statement);
        return statement.substring(start, statement.indexOf('$', start + 1) + 1);
    }

    /**
     * {@code $$}, unless the query contains it, else a tagged quote that the query does not contain.
     */
    private static String dollarQuote(String query) {
        if (!query.contains(DOLLAR_QUOTE)) {
            return DOLLAR_QUOTE;
        }
        String quote = "$" + TAGGED_QUOTE + "$";
        for (int i = 1; query.contains(quote); i++) {
            quote = "$" + TAGGED_QUOTE + i + "$";
        }
        return quote;
    }

    private static String withoutFinalSemicolon(String cypher) {
        String masked = mask(cypher);
        int end = masked.stripTrailing().length();
        return end > 0 && masked.charAt(end - 1) == ';' ? cypher.substring(0, end - 1) : cypher;
    }

    /**
     * Replaces the graph token of a statement, which is the first argument of {@code cypher()}. The Cypher query is
     * left as it is.
     *
     * @param statement A statement built by {@link #wrap(String)}
     * @param graph     The graph name
     * @return The statement to run
     */
    public static String forGraph(String statement, String graph) {
        int cypher = quoteStart(statement);
        // A statement without Cypher, such as one that creates an index, is written by the query builder
        return cypher < 0 ? statement.replace(GRAPH_TOKEN, graph) : statement.substring(0, cypher).replace(GRAPH_TOKEN, graph) + statement.substring(cypher);
    }

    /**
     * Checks a graph name can be written into a statement.
     *
     * @param graph The graph name
     * @return The graph name
     * @throws IllegalArgumentException if the name is not a valid identifier, or is too long
     */
    public static String validateGraphName(String graph) {
        if (!GRAPH_NAME.matcher(graph).matches()) {
            throw new IllegalArgumentException("Invalid Apache AGE graph name: " + graph);
        }
        if (graph.length() > MAX_NAME_LENGTH) {
            // PostgreSQL truncates a longer name, which could then be that of another graph
            throw new IllegalArgumentException("Apache AGE graph name [" + graph + "] is longer than " + MAX_NAME_LENGTH + " characters");
        }
        return graph;
    }

    /**
     * Checks the graph of a tenant can be written into a statement and is that tenant's own: a tenant cannot share the
     * configured graph, or a schema of the database that is not a graph.
     *
     * @param graph        The graph name
     * @param defaultGraph The configured graph, used when there is no tenant
     * @return The graph name
     * @throws IllegalArgumentException if the name is not a valid identifier, or is reserved
     * @since 5.3.0
     */
    public static String validateTenantGraphName(String graph, String defaultGraph) {
        return validateTenantGraphName(graph, Set.of(defaultGraph));
    }

    /**
     * Checks the graph of a tenant can be written into a statement and is that tenant's own: a tenant cannot share a
     * configured graph, that of any data source, or a schema of the database that is not a graph.
     *
     * @param graph            The graph name
     * @param configuredGraphs The configured graphs of the data sources, used when there is no tenant
     * @return The graph name
     * @throws IllegalArgumentException if the name is not a valid identifier, or is reserved
     * @since 5.3.0
     */
    public static String validateTenantGraphName(String graph, Collection<String> configuredGraphs) {
        validateGraphName(graph);
        String lowerCase = graph.toLowerCase(Locale.ROOT);
        if (RESERVED_SCHEMAS.contains(lowerCase) || lowerCase.startsWith("pg_")) {
            throw new IllegalArgumentException("Apache AGE graph name [" + graph + "] of a tenant is a reserved schema of the database");
        }
        if (configuredGraphs.contains(graph)) {
            throw new IllegalArgumentException("Apache AGE graph name [" + graph + "] of a tenant is that of a configured graph");
        }
        return graph;
    }

    private static boolean hasParameters(String cypher) {
        Matcher matcher = PARAMETER.matcher(mask(cypher));
        while (matcher.find()) {
            if (!isRuntimeToken(matcher.group())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a parameter is a token the runtime replaces before the statement runs: a path limit, the configured
     * maximum depth, the direction of a path, or the depth of a criterion, which the token is followed by.
     */
    private static boolean isRuntimeToken(String parameter) {
        if (RUNTIME_TOKENS.contains(parameter)) {
            return true;
        }
        String depth = PathQueryDefinition.CRITERIA_DEPTH_TOKEN;
        return parameter.startsWith(depth) && parameter.length() > depth.length()
            && parameter.substring(depth.length()).chars().allMatch(Character::isDigit);
    }

    /**
     * The names of the columns a Cypher query returns: the alias of each item of its last {@code RETURN} clause,
     * or the expression itself when it has none.
     *
     * @param cypher The query
     * @return The column names, empty if the query returns nothing
     */
    private static List<String> returnColumns(String cypher) {
        String masked = mask(cypher);
        String upper = masked.toUpperCase(Locale.ENGLISH);
        int returnIndex = lastTopLevelKeyword(upper, "RETURN");
        if (returnIndex < 0) {
            return List.of();
        }
        int start = returnIndex + "RETURN".length();
        int end = masked.length();
        for (String keyword : List.of("ORDER", "SKIP", "LIMIT", "UNION")) {
            int index = nextTopLevelKeyword(upper, keyword, start);
            if (index >= 0 && index < end) {
                end = index;
            }
        }
        String items = withoutDistinct(withoutOuterComments(cypher.substring(start, end)));
        List<String> columns = new ArrayList<>();
        for (String item : splitTopLevel(items, mask(items))) {
            columns.add(columnName(withoutOuterComments(item)));
        }
        return columns;
    }

    private static String withoutDistinct(String items) {
        String maskedItems = mask(items);
        if (maskedItems.toUpperCase(Locale.ENGLISH).startsWith(DISTINCT)
            && (maskedItems.length() == DISTINCT.length() || !isNameCharacter(maskedItems.charAt(DISTINCT.length())))) {
            return withoutOuterComments(items.substring(DISTINCT.length()));
        }
        return items;
    }

    /**
     * The name of the column of a returned item: its alias, or the expression itself when it has none.
     */
    private static String columnName(String item) {
        if (item.equals("*")) {
            throw new IllegalArgumentException("RETURN * is not supported with Apache AGE, name the returned columns");
        }
        Matcher matcher = ALIAS.matcher(mask(item));
        if (matcher.matches()) {
            String alias = item.substring(matcher.start(2), matcher.end(2));
            return alias.startsWith("`") ? alias.substring(1, alias.length() - 1) : alias;
        }
        return item;
    }

    /**
     * Removes the whitespace and comments around some text, which the mask has replaced by spaces.
     */
    private static String withoutOuterComments(String text) {
        String masked = mask(text);
        int length = masked.stripTrailing().length();
        int start = length - masked.substring(0, length).stripLeading().length();
        return text.substring(start, length);
    }

    private static List<String> splitTopLevel(String items, String masked) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(items.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(items.substring(start));
        return parts;
    }

    private static int lastTopLevelKeyword(String upper, String keyword) {
        int found = -1;
        int index = nextTopLevelKeyword(upper, keyword, 0);
        while (index >= 0) {
            found = index;
            index = nextTopLevelKeyword(upper, keyword, index + keyword.length());
        }
        return found;
    }

    private static int nextTopLevelKeyword(String upper, String keyword, int from) {
        int depth = 0;
        for (int i = 0; i < upper.length(); i++) {
            char c = upper.charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (i >= from && depth == 0 && upper.startsWith(keyword, i)
                && (i == 0 || !isNameCharacter(upper.charAt(i - 1)))
                && (i + keyword.length() == upper.length() || !isNameCharacter(upper.charAt(i + keyword.length())))
                && !isAlias(upper, i)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * A property access such as {@code n.limit} or a parameter such as {@code $skip} is a name, not a clause.
     */
    private static boolean isNameCharacter(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '$' || c == '`';
    }

    /**
     * A word after {@code AS} is an alias, not a clause, as in {@code RETURN count(n) AS limit}.
     */
    private static boolean isAlias(String upper, int index) {
        int i = index - 1;
        while (i >= 0 && Character.isWhitespace(upper.charAt(i))) {
            i--;
        }
        return i >= 1 && upper.charAt(i) == 'S' && upper.charAt(i - 1) == 'A'
            && (i < 2 || !isNameCharacter(upper.charAt(i - 2)));
    }

    private static String mask(String query) {
        return LiteralMasker.mask(query);
    }
}
