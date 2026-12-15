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
package io.micronaut.data.runtime.operations.internal.sql;

import io.micronaut.aop.InvocationContext;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.TypeRole;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.CursoredPageable;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Pageable.Cursor;
import io.micronaut.data.model.Pageable.Mode;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.Sort.Order;
import io.micronaut.data.model.query.builder.sql.AbstractSqlLikeQueryBuilder;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.vector.search.ScoringFunction;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.QueryResultInfo;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.runtime.operations.internal.query.DefaultBindableParametersPreparedQuery;
import io.micronaut.data.runtime.operations.internal.query.DummyPreparedQuery;
import io.micronaut.data.runtime.query.internal.DelegatePreparedQuery;
import io.micronaut.data.runtime.query.internal.DelegateStoredQuery;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.micronaut.data.runtime.query.internal.DefaultPreparedQuery.hasReturnTypeInRole;
import static io.micronaut.data.runtime.query.internal.DefaultPreparedQuery.getParametersOfType;

/**
 * Implementation of {@link SqlPreparedQuery}.
 *
 * @param <E> The entity type
 * @param <R> The result type
 * @author Denis Stepanov
 * @since 3.5.0
 */
@Internal
public class DefaultSqlPreparedQuery<E, R> extends DefaultBindableParametersPreparedQuery<E, R> implements SqlPreparedQuery<E, R>, DelegatePreparedQuery<E, R> {

    // the relevance score a full-text SearchResults query projects, best match first
    private static final String SCORE_ORDER_BY = AbstractSqlLikeQueryBuilder.ORDER_BY_CLAUSE + TextSearchSupport.SCORE_ALIAS + " DESC";
    private static final Argument<ScoringFunction> SCORING_FUNCTION_ARGUMENT = Argument.of(ScoringFunction.class);

    @Nullable
    protected List<QueryParameterBinding> cursorQueryBindings;
    @Nullable
    protected List<PersistentPropertyPath> cursorProperties;
    protected final SqlStoredQuery<E, R> sqlStoredQuery;
    protected String query;
    @Nullable
    private ScoringFunction vectorScoringFunction;
    private final VectorScoringDialectSupport vectorScoringSupport;
    private final boolean bindPageableOrSort;
    /**
     * The index of the next positional parameter after an expanded query, which can have more parameters than
     * bindings, or 0 when the query was not expanded.
     */
    private int nextParameterIndex;

    public DefaultSqlPreparedQuery(PreparedQuery<E, R> preparedQuery) {
        this(preparedQuery, (SqlStoredQuery<E, R>) ((DelegateStoredQuery<Object, Object>) preparedQuery).getStoredQueryDelegate(), null);
    }

    public DefaultSqlPreparedQuery(PreparedQuery<E, R> preparedQuery, SqlStoredQuery<E, R> sqlStoredQuery) {
        this(preparedQuery, sqlStoredQuery, null);
    }

    public DefaultSqlPreparedQuery(PreparedQuery<E, R> preparedQuery,
                                   SqlStoredQuery<E, R> sqlStoredQuery,
                                   @Nullable VectorScoringSupportResolver vectorScoringSupportResolver) {
        super(preparedQuery);
        this.sqlStoredQuery = sqlStoredQuery;
        this.query = sqlStoredQuery.getQuery();
        this.vectorScoringSupport = resolveVectorScoringSupport(sqlStoredQuery.getDialect(), vectorScoringSupportResolver);
        this.vectorScoringFunction = vectorScoringSupport.defaultScoringFunction(this.query);
        applyAndValidateVectorScoringFunction();
        bindPageableOrSort = getQueryBindings().stream().anyMatch(p -> TypeRole.PAGEABLE.equals(p.getRole()) || TypeRole.SORT.equals(p.getRole()));
    }

    public DefaultSqlPreparedQuery(SqlStoredQuery<E, R> sqlStoredQuery) {
        this(sqlStoredQuery, null);
    }

    public DefaultSqlPreparedQuery(SqlStoredQuery<E, R> sqlStoredQuery,
                                   @Nullable VectorScoringSupportResolver vectorScoringSupportResolver) {
        super(new DummyPreparedQuery<>(sqlStoredQuery), null, sqlStoredQuery);
        this.sqlStoredQuery = sqlStoredQuery;
        this.query = sqlStoredQuery.getQuery();
        this.vectorScoringSupport = resolveVectorScoringSupport(sqlStoredQuery.getDialect(), vectorScoringSupportResolver);
        this.vectorScoringFunction = vectorScoringSupport.defaultScoringFunction(this.query);
        bindPageableOrSort = getQueryBindings().stream().anyMatch(p -> TypeRole.PAGEABLE.equals(p.getRole()) || TypeRole.SORT.equals(p.getRole()));
    }

    private static VectorScoringDialectSupport resolveVectorScoringSupport(
        Dialect dialect,
        @Nullable VectorScoringSupportResolver resolver
    ) {
        if (resolver != null) {
            return resolver.resolve(dialect);
        }
                return DefaultVectorScoringDialectSupport.INSTANCE;
    }

    private void applyAndValidateVectorScoringFunction() {
        InvocationContext<?, ?> invocationContext = this.invocationContext;
        if (invocationContext == null) {
            return;
        }
        if (!(invocationContext instanceof MethodInvocationContext<?, ?> methodInvocationContext)) {
            return;
        }
        List<ScoringFunction> scoringFunctions = getParametersOfType(SCORING_FUNCTION_ARGUMENT,
            methodInvocationContext,
            getConversionService());
        if (scoringFunctions.isEmpty()) {
            return;
        }
        if (scoringFunctions.size() > 1) {
            throw new IllegalArgumentException("Only one ScoringFunction parameter is allowed for vector derived search queries");
        }
        ScoringFunction selected = scoringFunctions.get(0);
        var supported = vectorScoringSupport.supportedScoringFunctions();
        if (!supported.contains(selected)) {
            throw new IllegalArgumentException("Scoring function " + selected + " is not supported for dialect " + getDialect() +
                ". Supported functions for current derived vector search are " + supported + ".");
        }
        if (selected != this.vectorScoringFunction) {
            // The query already uses its default scoring function
            this.query = vectorScoringSupport.adaptQueryForScoringFunction(this.query, selected);
            this.vectorScoringFunction = selected;
        }
    }

    /**
     * @return vector scoring function
     */
    @Nullable
    public ScoringFunction getVectorScoringFunction() {
        return vectorScoringFunction;
    }

    @Override
    public RuntimePersistentEntity<E> getPersistentEntity() {
        return sqlStoredQuery.getPersistentEntity();
    }

    @Override
    public PreparedQuery<E, R> getPreparedQueryDelegate() {
        return preparedQuery;
    }

    @Override
    public boolean isExpandableQuery() {
        return sqlStoredQuery.isExpandableQuery();
    }

    @Override
    public boolean isTextSearch() {
        return sqlStoredQuery.isTextSearch();
    }

    @Override
    public Dialect getDialect() {
        return sqlStoredQuery.getDialect();
    }

    @Override
    public SqlQueryBuilder getQueryBuilder() {
        return sqlStoredQuery.getQueryBuilder();
    }

    @Override
    public String getQuery() {
        return query;
    }

    @Nullable
    @Override
    public Map<QueryParameterBinding, Object> collectAutoPopulatedPreviousValues(E entity) {
        return sqlStoredQuery.collectAutoPopulatedPreviousValues(entity);
    }

    /**
     * Check if query need to be modified to expand parameters.
     *
     * @param entity The entity instance
     */
    @Override
    public void prepare(@Nullable E entity) {
        if (isExpandableQuery()) {
            SqlQueryBuilder queryBuilder = sqlStoredQuery.getQueryBuilder();
            PlaceholderFormat placeholderFormat = PlaceholderFormat.of(queryBuilder.positionalParameterFormat());
            String[] expandableQueryParts = sqlStoredQuery.getExpandableQueryParts();
            int queryLength = 0;
            for (String part : expandableQueryParts) {
                queryLength += part.length();
            }
            StringBuilder q = new StringBuilder(queryLength + 16 * expandableQueryParts.length);
            q.append(expandableQueryParts[0]);
            int queryParamIndex = 1;
            int inx = 1;
            for (QueryParameterBinding parameter : sqlStoredQuery.getQueryBindings()) {
                if (!parameter.isExpandable()) {
                    placeholderFormat.append(q, inx++);
                } else if (parameter.getRole() == null) {
                    Object parameterValue = getParameterValue(parameter);
                    int size = Math.max(1, sizeOf(parameterValue));
                    q.ensureCapacity(q.length() + size * placeholderFormat.lengthWithSeparator(inx + size) + 16);
                    for (int k = 0; k < size; k++) {
                        placeholderFormat.append(q, inx++);
                        if (k + 1 != size) {
                            q.append(',');
                        }
                    }
                } else if (TypeRole.PAGEABLE_REQUIRED.equals(parameter.getRole())) {
                    Pageable pageable = getPageableParameter(parameter);
                    if (!pageable.isUnpaged()) {
                        appendPageable(q, pageable, pageable.getLimit(), pageable.getSort(), parameter.getTableAlias(), inx);
                    } else if (pageable.getSort().isSorted() || sqlStoredQuery.isScoreOrderedWhenUnsorted()) {
                        appendSort(pageable.getSort(), q, sqlStoredQuery.getQueryBuilder(), parameter.getTableAlias());
                    }
                } else if (TypeRole.PAGEABLE.equals(parameter.getRole())) {
                    Pageable pageable = getPageableParameter(parameter);
                    appendPageable(q, pageable, pageable.getLimit(), pageable.getSort(), parameter.getTableAlias(), inx);
                } else if (TypeRole.SORT.equals(parameter.getRole())) {
                    Sort sort = getSortParameter(parameter);
                    appendSort(sort, q, sqlStoredQuery.getQueryBuilder(), parameter.getTableAlias());
                    Limit limit = sqlStoredQuery.getQueryLimit();
                    if (!limit.isLimited()) {
                        limit = getParameterInRole(TypeRole.LIMIT, Limit.class).orElse(limit);
                    }
                    if (limit.isLimited()) {
                        q.append(queryBuilder.buildLimitAndOffset(limit.maxResults(), limit.offset(), sqlStoredQuery.getAnnotationMetadata()));
                    }
                } else if (TypeRole.LIMIT.equals(parameter.getRole())) {
                    Sort sort = storedQuery.getSort();
                    if (sort.isSorted()) {
                        appendSort(sort, q, sqlStoredQuery.getQueryBuilder(), parameter.getTableAlias());
                    }
                    Limit limit = getLimitParameter(parameter);
                    if (limit.isLimited()) {
                        // Limit defined by the method name
                        q.append(queryBuilder.buildLimitAndOffset(limit.maxResults(), limit.offset(), sqlStoredQuery.getAnnotationMetadata()));
                    }
                }
                q.append(expandableQueryParts[queryParamIndex++]);
            }
            this.query = q.toString();
            this.nextParameterIndex = inx;
        }
    }

    private Pageable getPageableParameter(QueryParameterBinding parameter) {
        Object value = getParameterValue(parameter);
        if (value == null) {
            return Pageable.unpaged();
        }
        Pageable pageable = getConversionService()
            .convert(value, Pageable.class).orElseThrow(() -> new IllegalArgumentException("Unsupported parameter type " + parameter.getRole()));
        if (pageable.getMode() == Pageable.Mode.OFFSET && invocationContext != null && hasReturnTypeInRole(TypeRole.CURSORED_PAGE, CursoredPage.class, invocationContext, getConversionService())) {
            if (pageable.getNumber() == 0) {
                pageable = CursoredPageable.from(pageable.getSize(), pageable.getSort());
            } else {
                throw new IllegalArgumentException("Pageable with offset mode provided, but method must return a cursored page");
            }
        }
        Sort storedSort = storedQuery.getSort();
        if (storedSort.isSorted()) {
            pageable = pageable.withSort(storedSort.orders(pageable.getOrderBy()));
        }
        for (Sort sort : getParametersInRole(TypeRole.SORT, Sort.class)) {
            if (sort != pageable) {
                pageable = pageable.withSort(pageable.getSort().orders(sort.getOrderBy()));
            }
        }
        return pageable;
    }

    private Sort getSortParameter(QueryParameterBinding parameter) {
        Object value = getParameterValue(parameter);
        Sort sort = getConversionService()
            .convert(value, Sort.class).orElseThrow(() -> new IllegalArgumentException("Unsupported parameter type " + parameter.getRole()));
        Sort querySort = storedQuery.getSort();
        if (querySort.isSorted()) {
            sort = querySort.orders(sort.getOrderBy());
        }
        for (Object itemValue : getParametersInRole(TypeRole.SORT, Object.class)) {
            if (itemValue != value) {
                Sort sortItem = getConversionService().convert(itemValue, Sort.class).orElse(null);
                if (sortItem != null) {
                    sort = sort.orders(sortItem.getOrderBy());
                }
            }
        }
        return sort;
    }

    private Limit getLimitParameter(QueryParameterBinding parameter) {
        Object value = getParameterValue(parameter);
        return getConversionService()
            .convert(value, Limit.class).orElseThrow(() -> new IllegalArgumentException("Unsupported parameter type " + parameter.getRole()));
    }

    /**
     * Gets number of parameter values for the query parameter binding (used for IN for example).
     *
     * @param parameter the query binding parameter
     * @return number of parameter values in query parameter binding
     */
    protected int getQueryParameterValueSize(QueryParameterBinding parameter) {
        Object value = getParameterValue(parameter);
        return sizeOf(value);
    }

    @Nullable
    private Object getParameterValue(QueryParameterBinding parameter) {
        int parameterIndex = parameter.getParameterIndex();
        Object value;
        if (parameterIndex == -1) {
            value = parameter.getValue();
        } else {
            value = preparedQuery.getParameterArray()[parameterIndex];
        }
        return value;
    }

    public static Sort enhanceCursoredSort(Sort sort, boolean isBackwards, PersistentEntity persistentEntity) {
        // Create a sort for the cursored pagination. The sort must produce a unique
        // sorting on the rows. Therefore, we make sure id is present in it.
        List<Order> orders = new ArrayList<>(sort.getOrderBy());
        orders.addAll(identityOrders(persistentEntity, orders));
        sort = Sort.of(orders);
        if (isBackwards) {
            return reverseSort(sort);
        }
        return sort;
    }

    /**
     * The ascending orders of the identity properties of an entity that the given orders do not sort by yet. An
     * order that ignores case does not count: identifiers that differ only in case tie in it, so the raw identifier
     * still breaks the tie.
     */
    private static List<Order> identityOrders(PersistentEntity persistentEntity, List<Order> existing) {
        List<Order> orders = new ArrayList<>();
        for (PersistentProperty idProperty: persistentEntity.getIdentityProperties()) {
            PersistentEntityUtils.traversePersistentProperties(idProperty, (associations, property) -> {
                String prefix = String.join(".", associations.stream().map(Association::getName).toList());
                String propertyName = property.getName();
                String name = StringUtils.isEmpty(prefix) ? propertyName : prefix + "." + propertyName;
                if (existing.stream().noneMatch(o -> o.getProperty().equals(name) && !o.isIgnoreCase())
                    && orders.stream().noneMatch(o -> o.getProperty().equals(name))) {
                    orders.add(Order.asc(name));
                }
            });
        }
        return orders;
    }

    public static CursoredPageable enhancePageable(CursoredPageable cursored, PersistentEntity persistentEntity) {
        int requestedOrders = cursored.getSort().getOrderBy().size();
        Sort sort = enhanceCursoredSort(cursored.getSort(), cursored.isBackward(), persistentEntity);
        CursoredPageable enhanced = cursored.withSort(sort);
        Optional<Cursor> cursor = cursored.cursor();
        if (cursor.isPresent()) {
            Cursor expanded = expandCursor(cursor.get(), requestedOrders, sort.getOrderBy());
            if (expanded != cursor.get()) {
                enhanced = CursoredPageable.from(enhanced.getNumber(), expanded, enhanced.getMode(), enhanced.getSize(), sort, enhanced.requestTotal());
            }
        }
        return enhanced;
    }

    /**
     * Fills in the raw identity values of a cursor issued before a case-insensitive identity order got the raw
     * identity as a tie-breaker. Such a cursor has one value for the identity, which the added order reuses.
     *
     * @param cursor The cursor
     * @param requestedOrders The number of orders before the identity orders were appended
     * @param orders The orders, with the identity orders appended
     * @return The cursor with a value for each order, or the given cursor if it needs no change
     */
    private static Cursor expandCursor(Cursor cursor, int requestedOrders, List<Order> orders) {
        int[] reused = new int[orders.size()];
        int reusedCount = 0;
        for (int i = requestedOrders; i < orders.size(); i++) {
            reused[i] = caseInsensitiveOrderOf(orders.get(i).getProperty(), orders, requestedOrders);
            if (reused[i] >= 0) {
                reusedCount++;
            }
        }
        if (reusedCount == 0 || cursor.size() != orders.size() - reusedCount) {
            return cursor;
        }
        List<Object> values = new ArrayList<>(orders.size());
        int next = 0;
        for (int i = 0; i < orders.size(); i++) {
            if (i >= requestedOrders && reused[i] >= 0) {
                values.add(cursor.get(reused[i]));
            } else {
                values.add(cursor.get(next++));
            }
        }
        return Cursor.of(values);
    }

    /**
     * The index of the case-insensitive order on the given property among the requested orders, or -1.
     */
    private static int caseInsensitiveOrderOf(String property, List<Order> orders, int requestedOrders) {
        for (int j = 0; j < requestedOrders; j++) {
            Order order = orders.get(j);
            if (order.isIgnoreCase() && order.getProperty().equals(property)) {
                return j;
            }
        }
        return -1;
    }

    @Override
    public void attachPageable(Pageable pageable, Limit limit, Sort sort) {
        if (pageable.isUnpaged() && !pageable.isSorted() && !sqlStoredQuery.isScoreOrderedWhenUnsorted() || bindPageableOrSort) {
            return;
        }
        // A trailing FOR UPDATE stays at the end. The SQL Server lock hint follows the table name instead, so
        // the paging is appended after it
        int forUpdateIndex = this.query.lastIndexOf(SqlQueryBuilder.STANDARD_FOR_UPDATE_CLAUSE);
        StringBuilder builder = new StringBuilder(forUpdateIndex > -1 ? this.query.substring(0, forUpdateIndex) : this.query);
        // The cursor parameters follow the query parameters, which an expanded IN list can outnumber the bindings
        int paramIndex = nextParameterIndex > 0 ? nextParameterIndex : storedQuery.getQueryBindings().size() + 1;
        appendPageable(builder, pageable, limit, sort, null, paramIndex);
        if (forUpdateIndex > -1) {
            builder.append(this.query, forUpdateIndex, this.query.length());
        }
        this.query = builder.toString();
    }

    private void appendPageable(StringBuilder query,
                                Pageable pageable,
                                Limit limit,
                                Sort sort,
                                @Nullable
                                String tableAlias,
                                int paramIndex) {
        SqlQueryBuilder queryBuilder = sqlStoredQuery.getQueryBuilder();
        if (pageable instanceof CursoredPageable cursored) {
            if (!cursored.isSorted() && sqlStoredQuery.isScoreOrderedWhenUnsorted()) {
                // the cursor continues after the sort values of entity properties, which the score is not
                throw new IllegalArgumentException("A search ordered by relevance cannot be paged with an unsorted cursor: "
                    + "the cursor sorts by the identifier instead of the score. Use an offset Pageable, or sort the cursored page by entity properties");
            }
            cursored = enhancePageable(cursored, getPersistentEntity());
            String condition = buildCursorCondition(cursored, paramIndex, tableAlias);
            if (condition != null) {
                appendCursorCondition(query, condition, isRawQuery());
            }
            appendSort(cursored.getSort(), query, queryBuilder, tableAlias);
            query.append(queryBuilder.buildLimitAndOffset(cursored.getSize(), 0)); // Append limit
        } else {
            appendLimitOrOrderQueryPart(query, limit, sort, tableAlias);
        }
    }

    private void appendLimitOrOrderQueryPart(StringBuilder query,
                                             Limit limit,
                                             Sort sort,
                                             @Nullable
                                             String tableAlias) {
        SqlQueryBuilder queryBuilder = sqlStoredQuery.getQueryBuilder();
        appendSort(sort, query, queryBuilder, tableAlias);
        query.append(queryBuilder.buildLimitAndOffset(limit.maxResults(), limit.offset(), sqlStoredQuery.getAnnotationMetadata()));
    }

    private void appendSort(Sort sort, StringBuilder added, SqlQueryBuilder queryBuilder, @Nullable String tableAlias) {
        RuntimePersistentEntity<E> persistentEntity = getPersistentEntity();
        if (sort.isSorted()) {
            added.append(queryBuilder.buildOrderBy("", persistentEntity, sqlStoredQuery.getAnnotationMetadata(), sort, isNative(), tableAlias));
        } else if (sqlStoredQuery.isScoreOrderedWhenUnsorted()) {
            // a full-text search left its relevance order to the unsorted Pageable or Sort parameter
            added.append(SCORE_ORDER_BY);
            // the identity breaks ties, so rows of equal score neither repeat nor go missing across offset pages
            List<Order> tieBreakers = identityOrders(persistentEntity, List.of());
            if (!tieBreakers.isEmpty()) {
                String identityOrder = queryBuilder.buildOrderBy("", persistentEntity, sqlStoredQuery.getAnnotationMetadata(), Sort.of(tieBreakers), isNative(), tableAlias);
                int start = identityOrder.indexOf(AbstractSqlLikeQueryBuilder.ORDER_BY_CLAUSE);
                added.append(',').append(identityOrder.substring(start + AbstractSqlLikeQueryBuilder.ORDER_BY_CLAUSE.length()));
            }
        } else if (isSqlServerWithoutOrderBy(query, sqlStoredQuery.getDialect())) {
            // SQL server requires order by
            sort = sortById(persistentEntity);
            added.append(queryBuilder.buildOrderBy("", persistentEntity, sqlStoredQuery.getAnnotationMetadata(), sort, isNative(), tableAlias));
        }
    }

    /**
     * A utility method for reversing the sort.
     *
     * @param sort The current sort
     * @return reversed sort
     */
    private static Sort reverseSort(Sort sort) {
        if (!sort.isSorted()) {
            return sort;
        }
        // The reversed order also moves the nulls to the other end, so that a backward page is the exact
        // reverse of the forward order
        return Sort.of(sort.getOrderBy().stream()
            .map(order -> new Order(order.getProperty(), order.isAscending() ? Sort.Order.Direction.DESC : Sort.Order.Direction.ASC,
                order.isIgnoreCase(), reverse(order.getNullOrdering())))
            .toList());
    }

    private static Order.NullOrdering reverse(Order.NullOrdering nullOrdering) {
        return switch (nullOrdering) {
            case FIRST -> Order.NullOrdering.LAST;
            case LAST -> Order.NullOrdering.FIRST;
            case NONE -> Order.NullOrdering.NONE;
        };
    }

    /**
     * Builds the cursor condition for the next page. The order keys are compared the same way the {@code ORDER BY}
     * sorts them: case-insensitive keys with {@code LOWER}, and keys with an explicit null ordering with the nulls at
     * the requested end.
     *
     * @param cursoredPageable The pageable with the cursor
     * @param paramIndex The index of the first cursor parameter
     * @param tableAlias The table alias
     * @return The condition, or null on the first page, which has no cursor
     */
    @Nullable
    private String buildCursorCondition(@NonNull CursoredPageable cursoredPageable, int paramIndex, @Nullable String tableAlias) {
        RuntimePersistentEntity<Object> persistentEntity = (RuntimePersistentEntity<Object>) getPersistentEntity();
        List<Order> orders = cursoredPageable.getSort().getOrderBy();
        List<String> cursorPropertyNames = new ArrayList<>(orders.size());
        for (Order order : orders) {
            cursorPropertyNames.add(sqlStoredQuery.getQueryBuilder().buildPropertyByName(
                order.getProperty(), query, persistentEntity, getAnnotationMetadata(), isNative(), tableAlias
            ));
        }
        // Initialize cursor properties even on the first page. DTO cursor validation uses this metadata.
        List<PersistentPropertyPath> cursorPersistentPropertyPaths = getCursorProperties(cursoredPageable, persistentEntity);
        Optional<Cursor> optionalCursor = cursoredPageable.cursor();
        if (optionalCursor.isEmpty()) {
            return null;
        }
        Cursor cursor = optionalCursor.get();
        if (orders.size() != cursor.size()) {
            throw new IllegalArgumentException("The cursor must match the sorting size");
        }
        if (orders.isEmpty()) {
            throw new IllegalArgumentException("At least one sorting property must be supplied");
        }

        List<QueryParameterBinding> cursorBindings = new ArrayList<>(orders.size());
        for (int i = 0; i < orders.size(); ++i) {
            cursorBindings.add(new CursoredQueryParameterBinder(
                "cursor_" + i, cursorPersistentPropertyPaths.get(i).getProperty().getDataType(), cursor.get(i)
            ));
        }
        List<QueryParameterBinding> queryBindings = new ArrayList<>(orders.size() * (orders.size() + 1) / 2);
        cursorQueryBindings = queryBindings;
        CursorParameters parameters = new CursorParameters(getQueryBuilder().positionalParameterFormat(), paramIndex, queryBindings);

        List<String> disjuncts = new ArrayList<>(orders.size());
        for (int i = 0; i < orders.size(); ++i) {
            String disjunct = cursorDisjunct(i, orders, cursorPropertyNames, cursor, cursorBindings, parameters);
            if (disjunct != null) {
                disjuncts.add(disjunct);
            }
        }
        return disjuncts.isEmpty() ? "1 = 0" : String.join(" OR ", disjuncts);
    }

    /**
     * Builds disjunct {@code i} of the cursor condition: the keys before {@code i} equal the cursor and key {@code i}
     * comes after it.
     *
     * @param i The index of the key that comes after the cursor
     * @param orders The order keys
     * @param columns The column of each key
     * @param cursor The cursor
     * @param cursorBindings The binding of each cursor value
     * @param parameters The cursor parameters
     * @return The disjunct, or null if no row can come after the cursor in key {@code i}
     */
    @Nullable
    private static String cursorDisjunct(int i, List<Order> orders, List<String> columns, Cursor cursor,
                                         List<QueryParameterBinding> cursorBindings, CursorParameters parameters) {
        Order order = orders.get(i);
        boolean nullValue = isExplicitlyOrderedNull(order, cursor.get(i));
        if (nullValue && order.getNullOrdering() == Order.NullOrdering.LAST) {
            // Nothing comes after a null that is ordered last, so the remaining rows differ in a later key
            return null;
        }
        StringBuilder disjunct = new StringBuilder("(");
        for (int j = 0; j < i; ++j) {
            disjunct.append(cursorKeyEquals(orders.get(j), columns.get(j), cursor.get(j), cursorBindings.get(j), parameters))
                .append(" AND ");
        }
        String column = columns.get(i);
        if (nullValue) {
            // A null that is ordered first: every non-null value comes after it
            disjunct.append(column).append(" IS NOT NULL");
        } else {
            String comparison = cursorColumn(order, column) + (order.isAscending() ? " > " : " < ")
                + parameters.bind(order, cursorBindings.get(i));
            if (order.getNullOrdering() == Order.NullOrdering.LAST) {
                disjunct.append("(").append(comparison).append(" OR ").append(column).append(" IS NULL)");
            } else {
                disjunct.append(comparison);
            }
        }
        return disjunct.append(")").toString();
    }

    private static String cursorKeyEquals(Order order, String column, @Nullable Object value,
                                          QueryParameterBinding binding, CursorParameters parameters) {
        if (isExplicitlyOrderedNull(order, value)) {
            return column + " IS NULL";
        }
        return cursorColumn(order, column) + " = " + parameters.bind(order, binding);
    }

    private static boolean isExplicitlyOrderedNull(Order order, @Nullable Object value) {
        return value == null && order.getNullOrdering() != Order.NullOrdering.NONE;
    }

    /**
     * Adds the cursor condition to the query built so far, which ends before a trailing {@code FOR UPDATE}. The query
     * is not parsed; as before, an upper-case {@code WHERE} in it means the query has a condition:
     * <ul>
     *     <li>a query built by the query builder writes its condition in parentheses right before the paging, so the
     *     cursor condition is joined with {@code AND};</li>
     *     <li>in a query written by the user, the condition after the first {@code WHERE} is wrapped in parentheses
     *     first, so that an {@code OR} in it keeps its meaning.</li>
     * </ul>
     * Otherwise a {@code WHERE} is added.
     *
     * @param query The query built so far
     * @param condition The cursor condition
     * @param rawQuery Whether the query was written by the user
     */
    static void appendCursorCondition(StringBuilder query, String condition, boolean rawQuery) {
        int where = query.indexOf("WHERE");
        if (where == -1) {
            query.append(" WHERE (").append(condition).append(')');
            return;
        }
        if (rawQuery) {
            query.insert(where + "WHERE".length(), " (").append(')');
        }
        query.append(" AND (").append(condition).append(')');
    }

    private static String cursorColumn(Order order, String column) {
        return order.isIgnoreCase() ? "LOWER(" + column + ")" : column;
    }

    private List<PersistentPropertyPath> getCursorProperties(CursoredPageable cursoredPageable, RuntimePersistentEntity<Object> persistentEntity) {
        // Create a sort for the cursored pagination. The sort must produce a unique
        // sorting on the rows. Therefore, we make sure id is present in it.
        if (cursorProperties == null) {
            Sort sort = cursoredPageable.getSort();
            cursorProperties = new ArrayList<>(sort.getOrderBy().size());
            for (Order order : sort.getOrderBy()) {
                cursorProperties.add(persistentEntity.getPropertyPath(order.getProperty()));
            }
        }
        return cursorProperties;
    }

    /**
     * Modify pageable based on the scan results.
     * This is required for cursored pageable, as cursor is created from the results.
     *
     * @param results The scanning results
     * @param pageable The pageable sent by user
     * @return The updated pageable
     * @since 4.8.0
     */
    @Internal
    @Nullable
    public List<Cursor> createCursors(List<Object> results, Pageable pageable) {
        return createCursors(results, pageable, (RuntimePersistentEntity<Object>) getPersistentEntity());
    }

    /**
     * Modify pageable based on the scan results.
     * This is required for cursored pageable, as cursor is created from the results.
     *
     * @param results The scanning results
     * @param pageable The pageable sent by user
     * @param runtimePersistentEntity The runtime persistent entity. Actual repository persistent
     *                                entity type or custom runtime persistent entity in case of DTO projection.
     * @return The updated pageable
     * @since 4.8.0
     */
    @Nullable
    @Internal
    public List<Cursor> createCursors(List<Object> results, Pageable pageable, RuntimePersistentEntity<Object> runtimePersistentEntity) {
        if (pageable.getMode() != Mode.CURSOR_NEXT && pageable.getMode() != Mode.CURSOR_PREVIOUS) {
            return null;
        }
        if (CollectionUtils.isEmpty(results)) {
            return List.of();
        }

        if (pageable.getMode() == Mode.CURSOR_PREVIOUS) {
            Collections.reverse(results);
        }
        CursoredPageable cursoredPageable = enhancePageable((CursoredPageable) pageable, runtimePersistentEntity);
        List<PersistentPropertyPath> cursorPersistentPropertyPaths = getCursorProperties(cursoredPageable, runtimePersistentEntity);
        List<Cursor> cursors = new ArrayList<>(results.size());
        boolean isDto = preparedQuery.isDtoProjection();
        for (Object result : results) {
            List<Object> cursorElements = new ArrayList<>(cursorPersistentPropertyPaths.size());
            for (PersistentPropertyPath property : cursorPersistentPropertyPaths) {
                if (isDto) {
                    PersistentPropertyPath dtoProperty = runtimePersistentEntity.getPropertyPath(property.getPath());
                    if (dtoProperty == null) {
                        throw new IllegalStateException("DTO projection " + runtimePersistentEntity + " must contain property " + property.getPath());
                    }
                    cursorElements.add(dtoProperty.getPropertyValue(result));
                } else {
                    cursorElements.add(property.getPropertyValue(result));
                }
            }
            cursors.add(Cursor.of(cursorElements));
        }
        return cursors;
    }

    @Override
    public void bindParameters(Binder binder, @Nullable E entity, @Nullable Map<QueryParameterBinding, Object> previousValues) {
        super.bindParameters(binder, entity, previousValues);
        if (cursorQueryBindings != null) {
            for (QueryParameterBinding queryParameterBinding : cursorQueryBindings) {
                binder.bindOne(queryParameterBinding, queryParameterBinding.getValue());
            }
        }
    }

    @Override
    @Nullable
    public QueryResultInfo getQueryResultInfo() {
        return sqlStoredQuery.getQueryResultInfo();
    }

    @Override
    @Nullable
    public InvocationContext<?, ?> getInvocationContext() {
        return invocationContext;
    }

    /**
     * Build a sort for ID for the given entity.
     *
     * @param persistentEntity The entity
     * @param <K>              The entity type
     * @return The sort
     */
    @NonNull
    private <K> Sort sortById(RuntimePersistentEntity<K> persistentEntity) {
        if (!persistentEntity.hasIdentity()) {
            throw new DataAccessException("Pagination requires an entity ID on SQL Server");
        }
        return Sort.unsorted().order(Order.asc(persistentEntity.getIdentity().getName()));
    }

    /**
     * In the dialect SQL server and is order by required.
     *
     * @param query   The query
     * @param dialect The dialect
     * @return True if it is
     */
    private boolean isSqlServerWithoutOrderBy(String query, Dialect dialect) {
        return dialect == Dialect.SQL_SERVER && !query.contains(AbstractSqlLikeQueryBuilder.ORDER_BY_CLAUSE);
    }

    /**
     * Compute the size of the given object.
     *
     * @param value The value
     * @return The size
     */
    protected int sizeOf(@Nullable Object value) {
        if (value == null) {
            return 1;
        }
        if (value instanceof Collection<?> collection) {
            return collection.size();
        } else if (value instanceof Iterable<?> iterable) {
            int i = 0;
            for (Object ignored : iterable) {
                i++;
            }
            return i;
        } else if (value.getClass().isArray()) {
            return Array.getLength(value);
        }
        return 1;
    }

    private record CursoredQueryParameterBinder(
        String name,
        DataType dataType,
        Object value
    ) implements QueryParameterBinding {
        @Override
        public String getName() {
            return name;
        }

        @Override
        public DataType getDataType() {
            return dataType;
        }

        @Override
        public Object getValue() {
            return value;
        }
    }

    /**
     * The parameters of the cursor condition. They are numbered in the order they are added to the condition, and the
     * binding of each one is recorded in that order.
     *
     * @param format The positional parameter format
     * @param firstIndex The index of the first cursor parameter
     * @param bindings The bindings of the parameters added so far
     */
    private record CursorParameters(String format, int firstIndex, List<QueryParameterBinding> bindings) {

        String bind(Order order, QueryParameterBinding binding) {
            String parameter = String.format(format, firstIndex + bindings.size());
            bindings.add(binding);
            return order.isIgnoreCase() ? "LOWER(" + parameter + ")" : parameter;
        }
    }

    /**
     * A positional parameter format, such as {@code ?}, {@code $%s} or {@code @p%s}, applied without
     * {@link String#format} when the format is a literal or has a single {@code %s}.
     *
     * @param format The format
     * @param prefix The text before the parameter index, or the whole literal
     * @param suffix The text after the parameter index, {@code null} when the format doesn't contain the index
     * @param formatted Whether the format has to go through {@link String#format}
     */
    record PlaceholderFormat(String format, String prefix, @Nullable String suffix, boolean formatted) {

        private static final String INDEX = "%s";
        private static final PlaceholderFormat DEFAULT = new PlaceholderFormat(SqlQueryBuilder.DEFAULT_POSITIONAL_PARAMETER_MARKER,
            SqlQueryBuilder.DEFAULT_POSITIONAL_PARAMETER_MARKER, null, false);
        // The last other format parsed, an application usually has at most one
        private static volatile PlaceholderFormat last = DEFAULT;

        static PlaceholderFormat of(String format) {
            if (format.equals(DEFAULT.format)) {
                return DEFAULT;
            }
            PlaceholderFormat placeholderFormat = last;
            if (!format.equals(placeholderFormat.format)) {
                placeholderFormat = parse(format);
                last = placeholderFormat;
            }
            return placeholderFormat;
        }

        private static PlaceholderFormat parse(String format) {
            int index = format.indexOf('%');
            if (index == -1) {
                // String.format ignores the index argument of a format without a specifier
                return new PlaceholderFormat(format, format, null, false);
            }
            if (format.startsWith(INDEX, index) && format.indexOf('%', index + INDEX.length()) == -1) {
                return new PlaceholderFormat(format, format.substring(0, index), format.substring(index + INDEX.length()), false);
            }
            return new PlaceholderFormat(format, format, null, true);
        }

        void append(StringBuilder builder, int index) {
            if (formatted) {
                builder.append(String.format(format, index));
            } else if (suffix == null) {
                builder.append(prefix);
            } else {
                builder.append(prefix).append(index).append(suffix);
            }
        }

        /**
         * The capacity to reserve for each placeholder of an expanded parameter: the longest placeholder up to the given
         * index, plus one for the separator that follows it. Only a sizing hint, the builder still grows if needed.
         *
         * @param maxIndex The highest index that will be appended
         * @return The length of a placeholder with its separator, when the format doesn't need formatting
         */
        int lengthWithSeparator(int maxIndex) {
            int length = prefix.length() + 1;
            if (suffix != null) {
                length += suffix.length() + Integer.toString(maxIndex).length();
            }
            return length;
        }
    }
}
