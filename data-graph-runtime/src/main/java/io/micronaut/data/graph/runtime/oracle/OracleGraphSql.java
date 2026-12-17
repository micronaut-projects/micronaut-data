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
package io.micronaut.data.graph.runtime.oracle;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.model.query.builder.LiteralMasker;
import io.micronaut.data.graph.model.query.builder.OracleGraphQueryBuilder;
import io.micronaut.data.graph.runtime.GraphValueEncoders;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.operations.internal.sql.DefaultSqlPreparedQuery;
import io.micronaut.data.runtime.operations.internal.sql.DefaultSqlStoredQuery;
import io.micronaut.data.runtime.operations.internal.sql.SqlStoredQuery;
import io.micronaut.data.runtime.query.internal.DelegateStoredQuery;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Iterator;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The parts of Oracle property graph operations shared by the JDBC and R2DBC drivers: the SQL writes on vertex tables
 * and the sorting and paging of graph queries.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class OracleGraphSql {

    private static final Pattern ORDER_BY = Pattern.compile("(?<![.\\w])ORDER\\s+BY\\b");
    private static final Pattern LIMIT_CLAUSE = Pattern.compile("(?<![.\\w])(LIMIT|OFFSET|FETCH\\s+(NEXT|FIRST))\\b");
    private static final SqlQueryBuilder SQL_QUERY_BUILDER = new SqlQueryBuilder(Dialect.ORACLE);

    private OracleGraphSql() {
    }

    /**
     * Writes are SQL over the vertex tables, compiled like those of a JDBC repository, so their stored queries are SQL
     * stored queries.
     *
     * @param storedQuery       The stored query
     * @param entity            The root entity
     * @param conversionService The conversion service
     * @param <E>               The entity type
     * @param <R>               The result type
     * @return The SQL stored query of a write, or null for a graph query
     */
    public static <E, R> @Nullable StoredQuery<E, R> decorateWrite(StoredQuery<E, R> storedQuery,
                                                            RuntimePersistentEntity<E> entity,
                                                            DataConversionService conversionService) {
        return switch (storedQuery.getOperationType()) {
            case INSERT, UPDATE, DELETE, INSERT_RETURNING, UPDATE_RETURNING, DELETE_RETURNING ->
                new DefaultSqlStoredQuery<>(storedQuery, entity, SQL_QUERY_BUILDER, conversionService);
            default -> null;
        };
    }

    /**
     * Prepares a write with its SQL stored query.
     *
     * @param preparedQuery The prepared query
     * @param <E>           The entity type
     * @param <R>           The result type
     * @return The SQL prepared query of a write, or null for a graph query
     */
    @SuppressWarnings("unchecked")
    public static <E, R> @Nullable PreparedQuery<E, R> decorateWrite(PreparedQuery<E, R> preparedQuery) {
        if (preparedQuery instanceof DelegateStoredQuery<?, ?> delegate && delegate.getStoredQueryDelegate() instanceof SqlStoredQuery<?, ?> sqlStoredQuery) {
            return new DefaultSqlPreparedQuery<>(preparedQuery, (SqlStoredQuery<E, R>) sqlStoredQuery);
        }
        return null;
    }

    /**
     * Appends the ordering and paging of a query.
     *
     * @param query  The query
     * @param entity The entity
     * @param sort   The sort, or null
     * @param limit  The limit, or null
     */
    public static void appendSortAndLimit(StringBuilder query, RuntimePersistentEntity<?> entity, @Nullable Sort sort, @Nullable Limit limit) {
        String masked = LiteralMasker.mask(query.toString(), true).toUpperCase(Locale.ENGLISH);
        if (sort != null && sort.isSorted()) {
            if (ORDER_BY.matcher(masked).find()) {
                throw new DataAccessException("Cannot apply the sort " + sort.getOrderBy() + " to the query [" + query + "]: it declares ORDER BY itself");
            }
            appendOrderBy(query, entity, sort);
        }
        if (limit != null && limit.isLimited()) {
            if (LIMIT_CLAUSE.matcher(masked).find()) {
                throw new DataAccessException("Cannot page the query [" + query + "]: it declares a limit itself");
            }
            if (query.indexOf(OracleGraphQueryBuilder.PATH_MATCH_COLUMN) >= 0) {
                // Each row is a step of a path, so a limit could cut a path short
                throw new DataAccessException("Cannot page the query [" + query + "]: its rows are the steps of paths");
            }
            appendLimit(query, limit);
        }
    }

    private static void appendOrderBy(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort) {
        StringBuilder orderBy = new StringBuilder(" ORDER BY ");
        Iterator<Sort.Order> iterator = sort.getOrderBy().iterator();
        while (iterator.hasNext()) {
            Sort.Order order = iterator.next();
            RuntimePersistentProperty<?> property = sortProperty(entity, order.getProperty());
            String expression = sortColumn(query, property);
            if (expression == null) {
                // A projection only exposes the columns it selects
                throw new DataAccessException("Cannot apply the sort " + sort.getOrderBy() + " to the query [" + query + "]: it does not return "
                    + quote("n" + OracleGraphQueryBuilder.SEPARATOR + property.getPersistedName()) + " or " + quote(property.getName()));
            }
            if (order.isIgnoreCase()) {
                expression = "LOWER(" + expression + ")";
            }
            orderBy.append(expression).append(order.isAscending() ? " ASC" : " DESC");
            switch (order.getNullOrdering()) {
                case FIRST -> orderBy.append(" NULLS FIRST");
                case LAST -> orderBy.append(" NULLS LAST");
                default -> {
                    // The default of the database: nulls sort as the highest value
                }
            }
            if (iterator.hasNext()) {
                orderBy.append(", ");
            }
        }
        query.append(orderBy);
    }

    /**
     * The column a query returns a property in: the column of the node for a query of nodes, or the alias that a
     * scalar or DTO projection selects the property as.
     */
    private static @Nullable String sortColumn(StringBuilder query, RuntimePersistentProperty<?> property) {
        String nodeColumn = quote("n" + OracleGraphQueryBuilder.SEPARATOR + property.getPersistedName());
        if (query.indexOf(nodeColumn) >= 0) {
            return nodeColumn;
        }
        String alias = quote(property.getName());
        return query.indexOf(" AS " + alias) >= 0 ? alias : null;
    }

    private static String quote(String name) {
        return '"' + name.replace("\"", "\"\"") + '"';
    }

    /**
     * Checks the nodes a returning write is given: a node, or an iterable of nodes, of the root entity. Other
     * parameters, such as a list of identifiers, are left alone.
     *
     * @param preparedQuery The prepared write
     * @param entity        The root entity
     * @param check         Checks a node beyond its relationships, such as its schemaless properties
     */
    public static void checkWrite(PreparedQuery<?, ?> preparedQuery, RuntimePersistentEntity<?> entity, Consumer<Object> check) {
        if (preparedQuery.getOperationType() == StoredQuery.OperationType.DELETE_RETURNING) {
            return;
        }
        Class<?> rootEntity = preparedQuery.getRootEntity();
        for (Object parameter : preparedQuery.getParameterArray()) {
            if (rootEntity.isInstance(parameter)) {
                checkNode(entity, parameter, check);
            } else if (parameter instanceof Iterable<?> values) {
                for (Object value : values) {
                    if (rootEntity.isInstance(value)) {
                        checkNode(entity, value, check);
                    }
                }
            }
        }
    }

    private static void checkNode(RuntimePersistentEntity<?> entity, Object node, Consumer<Object> check) {
        OracleGraphQueryBuilder.checkVertexWrite(entity, node);
        check.accept(node);
    }

    /**
     * Binds decimals as numbers. The shared encoders bind them as strings, which Oracle converts with the decimal
     * separator of the session (ORA-01722 where it is a comma) and which keeps an index on the column from being used.
     *
     * @param encoders The encoders of the Oracle operations
     */
    public static void registerEncoders(GraphValueEncoders encoders) {
        encoders.register(BigDecimal.class, (value, e) -> value);
        encoders.register(BigInteger.class, (value, e) -> new BigDecimal(value));
    }

    private static RuntimePersistentProperty<?> sortProperty(RuntimePersistentEntity<?> entity, String name) {
        RuntimePersistentProperty<?> property = entity.getPropertyByName(name);
        if (property == null && entity.hasIdentity() && entity.getIdentity().getName().equals(name)) {
            property = entity.getIdentity();
        }
        if (property == null) {
            throw new IllegalArgumentException("Cannot sort on non-existent property: " + name);
        }
        return property;
    }

    private static void appendLimit(StringBuilder query, Limit limit) {
        long offset = limit.offset();
        int max = limit.maxResults();
        if (offset > 0) {
            query.append(" OFFSET ").append(offset).append(" ROWS");
        }
        if (max > 0) {
            query.append(" FETCH NEXT ").append(max).append(" ROWS ONLY");
        }
    }
}
