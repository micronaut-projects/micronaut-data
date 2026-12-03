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
package io.micronaut.data.search.document.query;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.data.annotation.TenantId;
import io.micronaut.data.annotation.search.SearchFieldType;
import io.micronaut.data.annotation.search.SearchWeight;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.jpa.criteria.IExpression;
import io.micronaut.data.model.jpa.criteria.IPredicate;
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot;
import io.micronaut.data.model.jpa.criteria.impl.CriteriaUtils;
import io.micronaut.data.model.jpa.criteria.impl.DefaultOrder;
import io.micronaut.data.model.jpa.criteria.impl.expression.FunctionExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.UnaryExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.UnaryExpressionType;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ConjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.DisjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ExistsSubqueryPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.LikePredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.NegatedPredicate;
import io.micronaut.data.model.jpa.criteria.impl.selection.AliasedSelection;
import io.micronaut.data.model.jpa.criteria.impl.selection.CompoundSelection;
import io.micronaut.data.model.query.BindingParameter;
import io.micronaut.data.model.query.builder.QueryBuilder;
import io.micronaut.data.model.query.builder.QueryParameterBinding;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport;
import io.micronaut.data.model.query.impl.AdvancedPredicateVisitor;
import io.micronaut.data.model.search.MatchMode;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.model.search.TextMatchOptions;
import io.micronaut.data.model.search.UnsupportedSearchFeatureException;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.search.document.convert.SimpleQueryStringConverter;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds the JSON request body of an Elasticsearch or OpenSearch search from the criteria tree.
 *
 * <p>The body holds {@code query}, {@code sort}, {@code from} and {@code size}. Method parameters are
 * written as {@code {"$mn_qp": n}} objects that the runtime replaces with the bound values; wildcard
 * matches carry a {@code "$mn_wildcard"} hint so the runtime can build the pattern. A full-text match
 * renders a {@code simple_query_string} over the search fields, boosted by their weights, with the
 * search string converted to Lucene syntax at bind time.</p>
 *
 * @since 5.3.0
 */
@Internal
@Introspected
public final class DocumentSearchQueryBuilder implements QueryBuilder {

    /**
     * The key of a parameter placeholder object.
     */
    public static final String QUERY_PARAMETER_PLACEHOLDER = "$mn_qp";

    /**
     * The key carrying how a bound value is turned into a wildcard pattern.
     */
    public static final String WILDCARD_HINT = "$mn_wildcard";

    /**
     * The key carrying the escape character of a LIKE pattern bound at runtime: a placeholder of the
     * parameter holding it, which the runtime reads before it turns the pattern into a wildcard.
     */
    public static final String ESCAPE_HINT = "$mn_escape";

    /**
     * The field name Elasticsearch and OpenSearch use for the document id.
     */
    public static final String ID_FIELD = "_id";

    /**
     * The field name of the relevance score in sorts.
     */
    public static final String SCORE_FIELD = "_score";

    /**
     * The wildcard hint turning a bound cosine distance into the store's similarity threshold.
     */
    public static final String COSINE_SIMILARITY_HINT = "cosine_similarity";

    /**
     * Marks the body of a query that projects a count, which the operations run as a count request.
     */
    public static final String COUNT_MARKER = "$mn_count";

    /**
     * Carries why the selection of a query cannot be run by a document store, such as an attribute or an
     * aggregate projection; the runtime rejects the query with it when the method is invoked. It is not a
     * compile-time error, so the other methods of a repository that declares such a query keep working.
     */
    public static final String UNSUPPORTED_MARKER = "$mn_unsupported";

    /**
     * Marks a query that selects one or more attributes, such as {@code SELECT code} or a record/array
     * projection {@code SELECT name, quantity}: its value is the property path or ordered list of property
     * paths, which the runtime reads from the source of each hit instead of reading the entity.
     */
    public static final String PROJECTION_MARKER = "$mn_projection";

    /**
     * Compares two values rather than a field, such as the {@code 1 = 2} that an unmatchable restriction renders: the
     * runtime replaces it by {@code match_all} or {@code match_none} once the values are bound.
     */
    public static final String CONSTANT_EQUALS_MARKER = "$mn_constant_equals";

    /**
     * The hint turning a bound document id into the string form the {@code ids} query requires.
     */
    public static final String ID_HINT = "id";

    /**
     * The largest {@code k} and {@code num_candidates} of a {@code knn} query that Elasticsearch accepts.
     */
    public static final int MAX_KNN_CANDIDATES = 10_000;

    // the k of a knn query compiled without a limit; at runtime it grows to the window of hits the
    // request returns, for an unpaged query the vector-max-results ceiling, up to MAX_KNN_CANDIDATES
    private static final int DEFAULT_K = 10;
    private static final int DEFAULT_NUM_CANDIDATES = 100;

    private static final String KEYWORD_SUFFIX = ".keyword";
    private static final Map<String, String> RANGE_OPERATORS = Map.of("gt", ">", "gte", ">=", "lt", "<", "lte", "<=");
    private static final String QUERY = "query";
    private static final Map<String, Object> MATCH_ALL = Map.of("match_all", Map.of());
    private static final String BOOL = "bool";
    private static final String MUST = "must";
    private static final String MUST_NOT = "must_not";
    private static final String SHOULD = "should";
    private static final String TERM = "term";
    private static final String VALUE = "value";
    private static final String FIELD = "field";
    private static final String RANGE = "range";
    private static final String ORDER = "order";
    private static final String KNN = "knn";
    private static final String FILTER = "filter";
    // One fragment per field, like the single snippet the SQL stores return, of a pinned length so the
    // shape does not follow the store defaults (five fragments of 100 characters)
    private static final int HIGHLIGHT_FRAGMENTS = 1;
    private static final int HIGHLIGHT_FRAGMENT_SIZE = 100;

    @Override
    public boolean supportsSearchCapability(PersistentEntity entity, SearchCapability capability) {
        return true;
    }

    @Override
    @SuppressWarnings("NullAway")
    public QueryResult buildInsert(AnnotationMetadata repositoryMetadata, InsertQueryDefinition definition) {
        // Entities are indexed through the repository operations, not through a stored insert query
        rejectUnsupportedEntity(definition.persistentEntity());
        return null;
    }

    @Override
    public QueryResult buildSelect(AnnotationMetadata annotationMetadata, SelectQueryDefinition definition) {
        PersistentEntity entity = definition.persistentEntity();
        rejectUnsupportedEntity(entity);
        Bindings bindings = new Bindings();
        Map<String, Object> body = new LinkedHashMap<>();
        DocumentPredicateVisitor visitor = new DocumentPredicateVisitor(entity, bindings, definition.limit());
        body.put(QUERY, queryOf(definition, visitor));
        Object selection = unwrapSelection(definition.selection());
        if (selection instanceof UnaryExpression<?> unary && unary.getType() == UnaryExpressionType.COUNT) {
            // a COUNT projection, such as the Jakarta Data query SELECT count(this), runs as a count request
            body.put(COUNT_MARKER, true);
        }
        Object projection = projectionOf(selection);
        if (projection != null) {
            body.put(PROJECTION_MARKER, projection);
        }
        String unsupported = unsupportedSelection(definition);
        if (unsupported != null) {
            body.put(UNSUPPORTED_MARKER, unsupported);
        }
        if (visitor.minScore != null) {
            body.put("min_score", visitor.minScore);
        }
        addHighlight(definition, body);
        addSortAndPage(definition, body);
        return QueryResult.of(SearchJson.write(body), bindings.list);
    }

    /**
     * The selected paths a projection reads from each hit: one path, the paths of a selection of attributes
     * only, or {@code null} for the entity or another selection.
     */
    private static @Nullable Object projectionOf(@Nullable Object selection) {
        if (selection instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> projected) {
            return projected.getPropertyPath().getPath();
        }
        if (!(selection instanceof CompoundSelection<?> compound) || compound.getCompoundSelectionItems().isEmpty()) {
            return null;
        }
        List<String> paths = new ArrayList<>(compound.getCompoundSelectionItems().size());
        for (Selection<?> item : compound.getCompoundSelectionItems()) {
            if (!(unwrapSelection(item) instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> projected)) {
                return null;
            }
            paths.add(projected.getPropertyPath().getPath());
        }
        return paths;
    }

    private void addSortAndPage(SelectQueryDefinition definition, Map<String, Object> body) {
        List<Map<String, Object>> sort = new ArrayList<>();
        for (Order order : definition.order()) {
            sort.add(sortEntry(order));
        }
        if (!sort.isEmpty()) {
            body.put("sort", sort);
        }
        if (definition.offset() > 0) {
            body.put("from", definition.offset());
        }
        if (definition.limit() != -1) {
            body.put("size", definition.limit());
        }
    }

    @Override
    public QueryResult buildUpdate(AnnotationMetadata annotationMetadata, UpdateQueryDefinition definition) {
        // Entity updates re-index the whole document at runtime; the query only identifies the documents
        rejectUnsupportedEntity(definition.persistentEntity());
        Bindings bindings = new Bindings();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(QUERY, buildQuery(definition.predicate(), definition.persistentEntity(), bindings));
        return QueryResult.of(SearchJson.write(body), bindings.list);
    }

    @Override
    public QueryResult buildDelete(AnnotationMetadata annotationMetadata, DeleteQueryDefinition definition) {
        rejectUnsupportedEntity(definition.persistentEntity());
        Bindings bindings = new Bindings();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(QUERY, buildQuery(definition.predicate(), definition.persistentEntity(), bindings));
        return QueryResult.of(SearchJson.write(body), bindings.list);
    }

    /**
     * Why a selection cannot be run by a document store: a hit is a whole document, so the query can return the
     * entity, one of its attributes, a DTO built from the document or a count, but not an aggregate or a function.
     *
     * @param definition The query definition
     * @return The reason, or {@code null} when the selection is supported
     */
    @Nullable
    private static String unsupportedSelection(SelectQueryDefinition definition) {
        Object selection = unwrapSelection(definition.selection());
        if (selection instanceof UnaryExpression<?> unary && unary.getType() != UnaryExpressionType.COUNT) {
            return unsupportedFunction(unary);
        }
        if (selection instanceof CompoundSelection<?> compound) {
            for (Selection<?> item : compound.getCompoundSelectionItems()) {
                Object unwrapped = unwrapSelection(item);
                if (unwrapped instanceof UnaryExpression<?> unary) {
                    return unsupportedFunction(unary);
                }
            }
        }
        return null;
    }

    @Nullable
    private static Object unwrapSelection(@Nullable Object selection) {
        Object current = selection;
        while (current instanceof AliasedSelection<?> aliased) {
            current = aliased.getSelection();
        }
        return current;
    }

    private static String unsupportedFunction(UnaryExpression<?> unary) {
        return "Selecting " + unary.getType() + "(...) is not supported by document search stores; only the entity, a DTO of its properties or COUNT can be selected";
    }

    /**
     * Rejects an entity with a {@link TenantId} property: saving, updating and deleting an entity
     * address its document by id alone, so the tenant restriction that the queries carry would not
     * apply to them and a tenant could overwrite or delete the document of another. Also rejects a timestamp
     * {@code @Version}, which the external versions of the stores cannot check. The repository operations
     * call it again for every entity they read or write, which covers the repositories without query methods.
     *
     * @param entity The entity
     */
    @Internal
    public static void rejectUnsupportedEntity(PersistentEntity entity) {
        String tenantId = tenantIdProperty(entity, "", new IdentityHashMap<>());
        if (tenantId != null) {
            throw new UnsupportedOperationException("Discriminator multi-tenancy is not supported by document search stores: entity "
                + entity.getName() + " has the @TenantId property " + tenantId
                + ", but its documents are saved, updated and deleted by id without the tenant restriction");
        }
        PersistentProperty version = entity.hasVersion() ? entity.getVersion() : null;
        if (version != null && !version.getDataType().isNumeric()) {
            // a write is accepted when its external version is above the stored one, which the current time always is
            throw new UnsupportedOperationException("A timestamp @Version is not supported by document search stores: entity "
                + entity.getName() + " has the @Version property " + version.getName() + " of type " + version.getTypeName()
                + ", but the stores check a version as an external version number, which a write at the current time always passes;"
                + " declare a numeric @Version");
        }
    }

    private static @Nullable String tenantIdProperty(PersistentEntity entity, String prefix, Map<PersistentEntity, Boolean> visited) {
        if (visited.put(entity, Boolean.TRUE) != null) {
            return null;
        }
        for (PersistentProperty property : entity.getPersistentProperties()) {
            String found = null;
            if (property.getAnnotationMetadata().hasStereotype(TenantId.class)) {
                found = prefix + property.getName();
            } else if (property instanceof Embedded embedded) {
                found = tenantIdProperty(embedded.getAssociatedEntity(), prefix + property.getName() + ".", visited);
            }
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Override
    public String buildLimitAndOffset(long limit, long offset) {
        return "";
    }

    /**
     * Finds the {@link TextSearchSupport#HIGHLIGHT_FUNCTION} projections of a selection and registers their
     * fields; the fragments come back in each hit's {@code highlight} with the default {@code &lt;em&gt;} tags,
     * at most one fragment of about {@value #HIGHLIGHT_FRAGMENT_SIZE} characters per field.
     */
    private static void collectHighlightFields(Selection<?> selection, Map<String, Object> highlightFields) {
        if (selection instanceof AliasedSelection<?> aliased) {
            collectHighlightFields(aliased.getSelection(), highlightFields);
            return;
        }
        if (selection instanceof CompoundSelection<?> compound) {
            for (Selection<?> item : compound.getCompoundSelectionItems()) {
                collectHighlightFields(item, highlightFields);
            }
            return;
        }
        if (selection instanceof FunctionExpression<?> function && TextSearchSupport.HIGHLIGHT_FUNCTION.equals(function.getName())) {
            Expression<?> field = function.getExpressions().get(0);
            if (!(field instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> propertyPath)) {
                throw new IllegalStateException("A highlighted field must be a property, got: " + field);
            }
            highlightFields.put(fieldName(propertyPath.getPropertyPath()), Map.of());
        }
    }

    /** The predicate's query, or a nearest-neighbour {@code knn} when only a vector ordering asks for one. */
    private static Map<String, Object> queryOf(SelectQueryDefinition definition, DocumentPredicateVisitor visitor) {
        Map<String, Object> query = definition.predicate() == null ? MATCH_ALL : visitor.build(definition.predicate());
        if (!visitor.knnFields.isEmpty()) {
            return query;
        }
        // a vector ordering without a vector restriction is a nearest-neighbour search among the documents the
        // predicate selects
        for (Order order : definition.order()) {
            if (order.getExpression() instanceof FunctionExpression<?> function && VectorScoringDialectSupport.SCORE_FUNCTION.equals(function.getName())) {
                return withFilter(visitor.knn(function, null), MATCH_ALL.equals(query) ? List.of() : List.of(query));
            }
        }
        return query;
    }

    /**
     * Puts restrictions into the {@code filter} of a {@code knn} query, so the nearest neighbours are searched
     * among the documents they select rather than the top {@code k} being filtered afterwards. A filter the
     * clause already carries, from an inner conjunction, is kept: the restrictions are added to it.
     */
    private static Map<String, Object> withFilter(Map<String, Object> knnQuery, List<Map<String, Object>> filters) {
        if (filters.isEmpty()) {
            return knnQuery;
        }
        List<Map<String, Object>> combined = new ArrayList<>(filterClauses(knnQuery));
        for (Map<String, Object> filter : filters) {
            if (!combined.contains(filter)) {
                combined.add(filter);
            }
        }
        Map<String, Object> knn = new LinkedHashMap<>((Map<String, Object>) knnQuery.get(KNN));
        knn.put(FILTER, combined.size() == 1 ? combined.get(0) : Map.of(BOOL, Map.of(MUST, combined)));
        return Map.of(KNN, knn);
    }

    /** The restrictions in the {@code filter} of a {@code knn} query, one per AND condition. */
    private static List<Map<String, Object>> filterClauses(Map<String, Object> knnQuery) {
        Object filter = knnQuery.get(KNN) instanceof Map<?, ?> knn ? knn.get(FILTER) : null;
        if (filter == null) {
            return List.of();
        }
        List<Map<String, Object>> conjuncts = conjuncts((Map<String, Object>) filter);
        return conjuncts == null ? List.of((Map<String, Object>) filter) : conjuncts;
    }

    /** The clauses of a {@code bool} query holding only {@code must} clauses, or {@code null} for any other query. */
    @Nullable
    private static List<Map<String, Object>> conjuncts(Map<String, Object> query) {
        if (query.size() == 1 && query.get(BOOL) instanceof Map<?, ?> bool && bool.size() == 1 && bool.get(MUST) instanceof List<?> must) {
            return (List<Map<String, Object>>) must;
        }
        return null;
    }

    private static boolean isKnn(Map<String, Object> query) {
        return query.size() == 1 && query.get(KNN) instanceof Map<?, ?>;
    }

    private static void addHighlight(SelectQueryDefinition definition, Map<String, Object> body) {
        Map<String, Object> highlightFields = new LinkedHashMap<>();
        if (definition.selection() != null) {
            collectHighlightFields(definition.selection(), highlightFields);
        }
        if (highlightFields.isEmpty()) {
            return;
        }
        // One object per field, the ordered form every Elasticsearch client version accepts
        List<Map<String, Object>> fields = new ArrayList<>(highlightFields.size());
        for (Map.Entry<String, Object> field : highlightFields.entrySet()) {
            fields.add(Map.of(field.getKey(), field.getValue()));
        }
        Map<String, Object> highlight = new LinkedHashMap<>();
        highlight.put("number_of_fragments", HIGHLIGHT_FRAGMENTS);
        highlight.put("fragment_size", HIGHLIGHT_FRAGMENT_SIZE);
        highlight.put("fields", fields);
        body.put("highlight", highlight);
    }

    private Map<String, Object> buildQuery(@Nullable Predicate predicate, PersistentEntity entity, Bindings bindings) {
        if (predicate == null) {
            return MATCH_ALL;
        }
        DocumentPredicateVisitor visitor = new DocumentPredicateVisitor(entity, bindings, -1);
        Map<String, Object> query = visitor.build(predicate);
        if (!visitor.knnFields.isEmpty()) {
            // a knn query returns the k nearest neighbours only, so it cannot select every matching document
            throw new UnsupportedOperationException("A vector search cannot select the documents of a delete or an update in a document search store");
        }
        return query;
    }

    private Map<String, Object> sortEntry(Order order) {
        Expression<?> expression = order.getExpression();
        String field;
        if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> propertyPath) {
            field = keywordPath(propertyPath.getPropertyPath());
        } else if (expression instanceof FunctionExpression<?> function && TextSearchSupport.SCORE_FUNCTION.equals(function.getName())) {
            field = SCORE_FIELD;
        } else if (expression instanceof FunctionExpression<?> function && VectorScoringDialectSupport.SCORE_FUNCTION.equals(function.getName())) {
            // the nearest neighbours score highest, whatever the direction the distance ordering asked for
            return Map.of(SCORE_FIELD, Map.of(ORDER, "desc"));
        } else {
            throw new UnsupportedOperationException("Ordering by expression " + expression + " is not supported by document search stores");
        }
        Nulls nulls = order instanceof DefaultOrder<?> defaultOrder ? defaultOrder.getNullPrecedence() : Nulls.NONE;
        return Map.of(field, sortOptions(order.isAscending(), nulls == Nulls.FIRST, nulls == Nulls.LAST));
    }

    /**
     * The options of a sort entry: the direction and, when requested, where the documents without a value go.
     *
     * @param ascending Whether the order is ascending
     * @param nullsFirst Whether documents without a value come first
     * @param nullsLast Whether documents without a value come last
     * @return The options
     */
    public static Map<String, Object> sortOptions(boolean ascending, boolean nullsFirst, boolean nullsLast) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put(ORDER, ascending ? "asc" : "desc");
        if (nullsFirst || nullsLast) {
            options.put("missing", nullsFirst ? "_first" : "_last");
        }
        return options;
    }

    /**
     * The persisted field name of a property path.
     *
     * @param propertyPath The property path
     * @return The field name
     */
    public static String fieldName(PersistentPropertyPath propertyPath) {
        return propertyPath.getPath();
    }

    /**
     * The field used for exact matches and sorting: the {@code .keyword} sub-field of an analysed
     * search field, the field itself otherwise.
     *
     * @param propertyPath The property path
     * @return The field name
     */
    public static String keywordPath(PersistentPropertyPath propertyPath) {
        return isAnalysed(propertyPath.getProperty()) ? fieldName(propertyPath) + KEYWORD_SUFFIX : fieldName(propertyPath);
    }

    /**
     * @param property The property
     * @return Whether the property is an analysed text search field
     */
    public static boolean isAnalysed(PersistentProperty property) {
        for (SearchFieldType type : TextSearchSupport.searchFieldTypes(property.getAnnotationMetadata())) {
            if (type != SearchFieldType.KEYWORD) {
                return true;
            }
        }
        return false;
    }

    private static final class Bindings {
        private final List<QueryParameterBinding> list = new ArrayList<>();

        Map<String, Object> placeholder(BindingParameter parameter, @Nullable PersistentPropertyPath propertyPath, @Nullable String wildcard) {
            int index = list.size();
            BindingParameter.BindingContext context = BindingParameter.BindingContext.create()
                .index(index)
                .incomingMethodParameterProperty(propertyPath)
                .outgoingQueryParameterProperty(propertyPath);
            list.add(parameter.bind(context));
            Map<String, Object> placeholder = new LinkedHashMap<>();
            placeholder.put(QUERY_PARAMETER_PLACEHOLDER, index);
            if (wildcard != null) {
                placeholder.put(WILDCARD_HINT, wildcard);
            }
            return placeholder;
        }

        Map<String, Object> placeholder(BindingParameter parameter, String converterClassName) {
            int index = list.size();
            BindingParameter.BindingContext context = BindingParameter.BindingContext.create().index(index);
            list.add(TextSearchSupport.withConverter(parameter.bind(context), converterClassName));
            return Map.of(QUERY_PARAMETER_PLACEHOLDER, index);
        }
    }

    private static final class DocumentPredicateVisitor implements AdvancedPredicateVisitor<PersistentPropertyPath> {

        private final PersistentEntity entity;
        private final Bindings bindings;
        private final int limit;
        private final List<String> knnFields = new ArrayList<>();
        private Map<String, Object> result = Map.of();
        @Nullable
        private Object minScore;
        // the number of OR and NOT predicates around the one being visited, where a score restriction cannot apply
        private int scoreForbiddenDepth;
        // the opposite of each rendered script comparison, by identity: a must_not around a script would match
        // the documents missing a compared value, which SQL treats as unknown under NOT as well
        private final Map<Map<String, Object>, Map<String, Object>> negations = new IdentityHashMap<>();

        DocumentPredicateVisitor(PersistentEntity entity, Bindings bindings, int limit) {
            this.entity = entity;
            this.bindings = bindings;
            this.limit = limit;
        }

        /**
         * The {@code knn} query of a {@code mn_vector_score(field, vector)} function, in the Elasticsearch
         * shape; the OpenSearch transport translates it. {@code k} follows the requested size, both it and
         * {@code num_candidates} capped at {@value #MAX_KNN_CANDIDATES}, and the optional maximum cosine distance
         * becomes the store's similarity threshold.
         */
        Map<String, Object> knn(FunctionExpression<?> function, @Nullable Expression<?> maxDistance) {
            PersistentPropertyPath propertyPath = requireProperty(function.getExpressions().get(0)).getPropertyPath();
            Expression<?> vector = function.getExpressions().get(1);
            Map<String, Object> knn = new LinkedHashMap<>();
            knn.put(FIELD, fieldName(propertyPath));
            knn.put("query_vector", value(vector, propertyPath));
            int k = Math.min(limit > 0 ? limit : DEFAULT_K, MAX_KNN_CANDIDATES);
            knn.put("k", k);
            knn.put("num_candidates", Math.min(Math.max(k * 10, DEFAULT_NUM_CANDIDATES), MAX_KNN_CANDIDATES));
            if (maxDistance != null) {
                knn.put("similarity", distanceToSimilarity(maxDistance));
            }
            knnFields.add(fieldName(propertyPath));
            return Map.of(KNN, knn);
        }

        private Object distanceToSimilarity(Expression<?> maxDistance) {
            if (maxDistance instanceof BindingParameter parameter) {
                return bindings.placeholder(parameter, null, COSINE_SIMILARITY_HINT);
            }
            Object literal = Objects.requireNonNull(literal(maxDistance), "The maximum distance must be a parameter or a literal");
            return literal instanceof Number number ? 1d - number.doubleValue() : literal;
        }

        Map<String, Object> build(Predicate predicate) {
            visitPredicate(predicate);
            return result;
        }

        @Override
        public PersistentPropertyPath getRequiredProperty(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            return persistentPropertyPath.getPropertyPath();
        }

        private void visitPredicate(Expression<?> expression) {
            if (expression instanceof IPredicate predicate) {
                predicate.visitPredicate(this);
            } else if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?>) {
                visitIsTrue(expression);
            } else {
                throw new IllegalStateException("Unknown boolean expression: " + expression);
            }
        }

        private Map<String, Object> render(Expression<?> expression) {
            visitPredicate(expression);
            return result;
        }

        @Override
        public void visit(ConjunctionPredicate conjunction) {
            List<Map<String, Object>> must = new ArrayList<>();
            for (IExpression<Boolean> predicate : conjunction.getPredicates()) {
                Map<String, Object> rendered = render(predicate);
                List<Map<String, Object>> nested = conjuncts(rendered);
                if (nested != null) {
                    // an AND nested in an AND, as Specification.and and the tenant restriction compose them,
                    // is one list of conditions, so a knn query among them is found and filtered
                    must.addAll(nested);
                } else if (!MATCH_ALL.equals(rendered)) {
                    // match_all restricts nothing but adds 1.0 to every hit's score inside "must", which would
                    // shift the scores a min_score compares against
                    must.add(rendered);
                }
            }
            List<Map<String, Object>> knn = must.stream().filter(DocumentSearchQueryBuilder::isKnn).toList();
            // a knn query alone keeps the conditions an inner conjunction moved into its filter as scoring
            // clauses too once a minimum score is known, as in (A AND knn) AND score >= :min
            boolean filteredKnnWithMinScore = knn.size() == 1 && minScore != null && !filterClauses(knn.get(0)).isEmpty();
            if (knn.size() == 1 && (must.size() > 1 || filteredKnnWithMinScore)) {
                List<Map<String, Object>> filters = new ArrayList<>(must);
                filters.remove(knn.get(0));
                result = knnConjunction(knn.get(0), filters);
            } else if (must.isEmpty()) {
                result = MATCH_ALL;
            } else {
                result = must.size() == 1 ? must.get(0) : Map.of(BOOL, Map.of(MUST, must));
            }
        }

        /**
         * A {@code knn} query AND other conditions: the conditions select the documents the nearest neighbours
         * are searched among. With a minimum score they also stay scoring clauses beside the {@code knn} query,
         * including the ones an inner conjunction already moved into its filter, because the
         * {@code min_score} compares the score of every clause.
         */
        private Map<String, Object> knnConjunction(Map<String, Object> knnQuery, List<Map<String, Object>> filters) {
            Map<String, Object> filtered = withFilter(knnQuery, filters);
            if (minScore == null) {
                return filtered;
            }
            List<Map<String, Object>> must = new ArrayList<>();
            must.add(filtered);
            must.addAll(filterClauses(filtered));
            return Map.of(BOOL, Map.of(MUST, must));
        }

        @Override
        public void visit(DisjunctionPredicate disjunction) {
            List<Map<String, Object>> should = new ArrayList<>();
            scoreForbiddenDepth++;
            try {
                for (IExpression<Boolean> predicate : disjunction.getPredicates()) {
                    should.add(render(predicate));
                }
            } finally {
                scoreForbiddenDepth--;
            }
            if (should.size() == 1) {
                result = should.get(0);
                return;
            }
            Map<String, Object> bool = new LinkedHashMap<>();
            bool.put(SHOULD, should);
            bool.put("minimum_should_match", 1);
            result = Map.of(BOOL, bool);
        }

        @Override
        public void visit(NegatedPredicate negate) {
            scoreForbiddenDepth++;
            try {
                result = not(render(negate.getNegated()));
            } finally {
                scoreForbiddenDepth--;
            }
        }

        @Override
        public void visit(LikePredicate likePredicate) {
            PersistentPropertyPath propertyPath = requireProperty(likePredicate.getExpression()).getPropertyPath();
            StringBuilder hint = new StringBuilder("like");
            if (likePredicate.isCaseInsensitive()) {
                hint.append("_ignore_case");
            }
            BindingParameter boundEscape = null;
            if (likePredicate.getEscapeChar() instanceof LiteralExpression<?> escape && escape.getValue() instanceof Character c) {
                hint.append(':').append(c);
            } else if (likePredicate.getEscapeChar() instanceof BindingParameter parameter) {
                // a runtime criteria binds its literals as parameters, so the escape character arrives with the pattern
                boundEscape = parameter;
            }
            result = wildcard(propertyPath, likePredicate.getPattern(), hint.toString(), boundEscape);
            if (likePredicate.isNegated()) {
                result = Map.of(BOOL, Map.of(MUST_NOT, result));
            }
        }

        @Override
        public void visit(ExistsSubqueryPredicate existsSubqueryPredicate) {
            throw new UnsupportedOperationException("Subqueries are not supported by document search stores");
        }

        @Override
        public void visitIdEquals(Expression<?> expression) {
            result = Map.of("ids", Map.of("values", List.of(requireValue(idValue(expression), expression))));
        }

        @Override
        public void visitEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            if (isConstant(leftExpression) && isConstant(rightExpression)) {
                // two values, such as the 1 = 2 of an unmatchable restriction, compared when they are bound
                result = Map.of(CONSTANT_EQUALS_MARKER, List.of(value(leftExpression, null), value(rightExpression, null)));
                return;
            }
            if (fold(leftExpression) != PainlessScripts.Fold.NONE || fold(rightExpression) != PainlessScripts.Fold.NONE) {
                result = caseFoldedComparison(leftExpression, "==", rightExpression);
                return;
            }
            if (rightExpression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?>) {
                result = compareProperties(leftExpression, "==", rightExpression);
                return;
            }
            PersistentPropertyPath propertyPath = requireProperty(leftExpression).getPropertyPath();
            if (isIdentity(propertyPath) && !ignoreCase) {
                visitIdEquals(rightExpression);
                return;
            }
            if (ignoreCase) {
                // an ids query has no case folding, so an id compared ignoring case is matched as the keyword of the source
                result = Map.of(TERM, Map.of(keywordPath(propertyPath), Map.of(VALUE, value(rightExpression, propertyPath), "case_insensitive", true)));
                return;
            }
            result = Map.of(TERM, Map.of(keywordPath(propertyPath), value(rightExpression, propertyPath)));
        }

        @Override
        public void visitNotEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            visitEquals(leftExpression, rightExpression, ignoreCase);
            result = not(result);
        }

        @Override
        public void visitGreaterThan(Expression<?> leftExpression, Expression<?> rightExpression) {
            result = range(leftExpression, "gt", rightExpression);
        }

        @Override
        public void visitGreaterThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
            if (leftExpression instanceof FunctionExpression<?> function && TextSearchSupport.SCORE_FUNCTION.equals(function.getName())) {
                // a minimum relevance score is a request parameter, not a query clause, so it applies to the
                // whole query and can only be one of its top-level AND conditions
                if (scoreForbiddenDepth > 0) {
                    throw new UnsupportedOperationException("A minimum score applies to the whole search request and cannot be combined with OR or negated");
                }
                minScore = value(rightExpression, null);
                result = MATCH_ALL;
                return;
            }
            result = range(leftExpression, "gte", rightExpression);
        }

        @Override
        public void visitLessThan(Expression<?> leftExpression, Expression<?> rightExpression) {
            result = range(leftExpression, "lt", rightExpression);
        }

        @Override
        public void visitLessThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
            if (leftExpression instanceof FunctionExpression<?> function && VectorScoringDialectSupport.SCORE_FUNCTION.equals(function.getName())) {
                result = knn(function, rightExpression);
                return;
            }
            result = range(leftExpression, "lte", rightExpression);
        }

        @Override
        public void visitInBetween(Expression<?> value, Expression<?> from, Expression<?> to, boolean negated) {
            PainlessScripts.Fold fold = fold(value);
            if (fold != PainlessScripts.Fold.NONE) {
                // a range query has no case folding, so the bounds compare in a script, each bound folded only
                // when the query wraps it in a case function too
                PersistentPropertyPath propertyPath = requireProperty(unfold(value)).getPropertyPath();
                Object low = value(unfold(from), propertyPath);
                Object high = value(unfold(to), propertyPath);
                String field = keywordPath(propertyPath);
                result = negatable(PainlessScripts.caseFoldedRange(field, fold, low, fold(from), high, fold(to), false),
                    PainlessScripts.caseFoldedRange(field, fold, low, fold(from), high, fold(to), true));
            } else {
                PersistentPropertyPath propertyPath = requireProperty(value).getPropertyPath();
                Map<String, Object> bounds = new LinkedHashMap<>();
                bounds.put("gte", value(from, propertyPath));
                bounds.put("lte", value(to, propertyPath));
                result = Map.of(RANGE, Map.of(keywordPath(propertyPath), bounds));
            }
            if (negated) {
                result = not(result);
            }
        }

        @Override
        public void visitStartsWith(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            result = wildcard(requireProperty(leftExpression).getPropertyPath(), rightExpression, ignoreCase ? "starts_with_ignore_case" : "starts_with");
        }

        @Override
        public void visitEndsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            result = wildcard(requireProperty(leftExpression).getPropertyPath(), expression, ignoreCase ? "ends_with_ignore_case" : "ends_with");
        }

        @Override
        public void visitContains(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            result = wildcard(requireProperty(leftExpression).getPropertyPath(), expression, ignoreCase ? "contains_ignore_case" : "contains");
        }

        @Override
        public void visitRegexp(Expression<?> leftExpression, Expression<?> expression) {
            PersistentPropertyPath propertyPath = requireProperty(leftExpression).getPropertyPath();
            result = Map.of("regexp", Map.of(keywordPath(propertyPath), value(expression, propertyPath)));
        }

        @Override
        public void visitIsFalse(Expression<?> expression) {
            result = Map.of(TERM, Map.of(fieldName(requireProperty(expression).getPropertyPath()), false));
        }

        @Override
        public void visitIsTrue(Expression<?> expression) {
            result = Map.of(TERM, Map.of(fieldName(requireProperty(expression).getPropertyPath()), true));
        }

        @Override
        public void visitIsNotNull(Expression<?> expression) {
            result = Map.of("exists", Map.of(FIELD, fieldName(requireProperty(expression).getPropertyPath())));
        }

        @Override
        public void visitIsNull(Expression<?> expression) {
            visitIsNotNull(expression);
            result = Map.of(BOOL, Map.of(MUST_NOT, result));
        }

        @Override
        public void visitIsEmpty(Expression<?> expression) {
            PersistentPropertyPath propertyPath = requireProperty(expression).getPropertyPath();
            result = Map.of(BOOL, Map.of(SHOULD, List.of(
                Map.of(BOOL, Map.of(MUST_NOT, Map.of("exists", Map.of(FIELD, fieldName(propertyPath))))),
                Map.of(TERM, Map.of(keywordPath(propertyPath), ""))
            ), "minimum_should_match", 1));
        }

        @Override
        public void visitIsNotEmpty(Expression<?> expression) {
            visitIsEmpty(expression);
            result = Map.of(BOOL, Map.of(MUST_NOT, result));
        }

        @Override
        public void visitIn(Expression<?> expression, Collection<?> values, boolean negated) {
            PersistentPropertyPath propertyPath = requireProperty(expression).getPropertyPath();
            boolean identity = isIdentity(propertyPath);
            List<Object> rendered = new ArrayList<>(values.size());
            for (Object value : values) {
                if (identity) {
                    rendered.add(value instanceof Expression<?> e ? idValue(e) : String.valueOf(value));
                } else {
                    rendered.add(value instanceof Expression<?> e ? value(e, propertyPath) : value);
                }
            }
            result = identity
                ? Map.of("ids", Map.of("values", rendered))
                : Map.of("terms", Map.of(keywordPath(propertyPath), rendered));
            if (negated) {
                result = Map.of(BOOL, Map.of(MUST_NOT, result));
            }
        }

        @Override
        public void visitTextMatch(List<Expression<?>> fields, Expression<String> query, MatchMode mode) {
            visitTextMatch(fields, query, mode, TextMatchOptions.NONE);
        }

        @Override
        public void visitTextMatch(List<Expression<?>> fields, Expression<String> query, MatchMode mode, TextMatchOptions options) {
            if (!(query instanceof BindingParameter parameter)) {
                throw new IllegalStateException("A full-text search query must be a parameter, got: " + query);
            }
            if (options.fuzziness() > SimpleQueryStringConverter.MAX_FUZZINESS) {
                throw new UnsupportedSearchFeatureException(SearchCapability.FUZZINESS, "Lucene fuzzy matching beyond " + SimpleQueryStringConverter.MAX_FUZZINESS + " edits");
            }
            List<String> fieldNames = new ArrayList<>(fields.size());
            for (Expression<?> field : fields) {
                PersistentPropertyPath propertyPath = requireProperty(field).getPropertyPath();
                // a query-time boost replaces the index-time weight of the field
                Double boost = options.boostFor(propertyPath.getPath());
                SearchWeight weight = TextSearchSupport.searchFieldWeight(propertyPath.getProperty().getAnnotationMetadata());
                if (boost != null) {
                    fieldNames.add(fieldName(propertyPath) + "^" + boost);
                } else {
                    fieldNames.add(weight == null ? fieldName(propertyPath) : fieldName(propertyPath) + "^" + weight.numericWeight());
                }
            }
            Map<String, Object> simpleQueryString = new LinkedHashMap<>();
            simpleQueryString.put(QUERY, bindings.placeholder(parameter, SimpleQueryStringConverter.converterFor(mode, options.fuzziness())));
            simpleQueryString.put("fields", fieldNames);
            // Always "and": the converter spells any-term matching out with "|", so a negated term
            // excludes rather than matching every document without it
            if (mode != MatchMode.NATIVE) {
                simpleQueryString.put("default_operator", "and");
            } else {
                // a leading wildcard scans every term of the index
                simpleQueryString.put("allow_leading_wildcard", false);
            }
            if (mode == MatchMode.PREFIX) {
                // Analyze the prefix with the field analyzer, so a stemmed term such as "programming*" still matches
                simpleQueryString.put("analyze_wildcard", true);
            }
            if (options.language() != null) {
                // the query is analysed with the language's analyzer instead of each field's
                simpleQueryString.put("analyzer", DocumentSearchAnalyzers.analyzerFor(options.language()));
            }
            // the native syntax is the full query_string grammar, the portable one the safe simple_query_string
            result = Map.of(mode == MatchMode.NATIVE ? "query_string" : "simple_query_string", simpleQueryString);
        }

        private Map<String, Object> range(Expression<?> leftExpression, String operator, Expression<?> rightExpression) {
            if (fold(leftExpression) != PainlessScripts.Fold.NONE || fold(rightExpression) != PainlessScripts.Fold.NONE) {
                return caseFoldedComparison(leftExpression, Objects.requireNonNull(RANGE_OPERATORS.get(operator)), rightExpression);
            }
            if (rightExpression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?>) {
                return compareProperties(leftExpression, Objects.requireNonNull(RANGE_OPERATORS.get(operator)), rightExpression);
            }
            PersistentPropertyPath propertyPath = requireProperty(leftExpression).getPropertyPath();
            // the keyword sub-field of an analysed field, so a range compares whole values like equality and sort
            return Map.of(RANGE, Map.of(keywordPath(propertyPath), Map.of(operator, value(rightExpression, propertyPath))));
        }

        /** Compares two properties of a document, which the query DSL cannot do, in a script. */
        private Map<String, Object> compareProperties(Expression<?> leftExpression, String operator, Expression<?> rightExpression) {
            PersistentPropertyPath left = requireProperty(leftExpression).getPropertyPath();
            PersistentPropertyPath right = requireProperty(rightExpression).getPropertyPath();
            boolean numeric = left.getProperty().getDataType().isNumeric() && right.getProperty().getDataType().isNumeric();
            String leftField = keywordPath(left);
            String rightField = keywordPath(right);
            return negatable(PainlessScripts.compare(leftField, operator, rightField, numeric),
                PainlessScripts.compare(leftField, PainlessScripts.negate(operator), rightField, numeric));
        }

        /**
         * Compares the lower or upper case form of a property with a value, which the query DSL cannot do, in a
         * script; the value is folded only when the query wraps it in a case function too, as in SQL.
         */
        private Map<String, Object> caseFoldedComparison(Expression<?> leftExpression, String operator, Expression<?> rightExpression) {
            PersistentPropertyPath propertyPath = requireProperty(unfold(leftExpression)).getPropertyPath();
            String field = keywordPath(propertyPath);
            PainlessScripts.Fold fold = fold(leftExpression);
            PainlessScripts.Fold valueFold = fold(rightExpression);
            if (unfold(rightExpression) instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> right) {
                // two properties of the document, such as LOWER(title) = LOWER(author)
                String rightField = keywordPath(right.getPropertyPath());
                return negatable(PainlessScripts.caseFoldedCompareFields(field, fold, operator, rightField, valueFold),
                    PainlessScripts.caseFoldedCompareFields(field, fold, PainlessScripts.negate(operator), rightField, valueFold));
            }
            Object value = value(unfold(rightExpression), propertyPath);
            return negatable(PainlessScripts.caseFoldedCompare(field, fold, operator, value, valueFold),
                PainlessScripts.caseFoldedCompare(field, fold, PainlessScripts.negate(operator), value, valueFold));
        }

        /** Records the opposite of a script comparison, which a NOT renders instead of a must_not. */
        private Map<String, Object> negatable(Map<String, Object> query, Map<String, Object> negated) {
            negations.put(query, negated);
            negations.put(negated, query);
            return query;
        }

        /** The negation of a query: the opposite of a script comparison, or else a must_not around it. */
        private Map<String, Object> not(Map<String, Object> query) {
            Map<String, Object> negated = negations.get(query);
            return negated != null ? negated : Map.of(BOOL, Map.of(MUST_NOT, query));
        }

        /** The case function a string expression is wrapped in, if any. */
        private static PainlessScripts.Fold fold(Expression<?> expression) {
            if (expression instanceof UnaryExpression<?> unary) {
                if (unary.getType() == UnaryExpressionType.LOWER) {
                    return PainlessScripts.Fold.LOWER;
                }
                if (unary.getType() == UnaryExpressionType.UPPER) {
                    return PainlessScripts.Fold.UPPER;
                }
            }
            return PainlessScripts.Fold.NONE;
        }

        /** The operand of a lower or upper case function, which the script folds. */
        private static Expression<?> unfold(Expression<?> expression) {
            return fold(expression) == PainlessScripts.Fold.NONE ? expression : ((UnaryExpression<?>) expression).getExpression();
        }

        private Map<String, Object> wildcard(PersistentPropertyPath propertyPath, Expression<?> expression, String hint) {
            return wildcard(propertyPath, expression, hint, null);
        }

        private Map<String, Object> wildcard(PersistentPropertyPath propertyPath, Expression<?> expression, String hint, @Nullable BindingParameter boundEscape) {
            Map<String, Object> value;
            if (expression instanceof BindingParameter parameter) {
                value = bindings.placeholder(parameter, propertyPath, hint);
            } else {
                value = new LinkedHashMap<>();
                value.put(QUERY_PARAMETER_PLACEHOLDER, -1);
                value.put(WILDCARD_HINT, hint);
                value.put(VALUE, requireValue(literal(expression), expression));
            }
            if (boundEscape != null) {
                value.put(ESCAPE_HINT, bindings.placeholder(boundEscape, null, null));
            }
            Map<String, Object> options = new LinkedHashMap<>();
            options.put(VALUE, value);
            if (hint.contains("_ignore_case")) {
                options.put("case_insensitive", true);
            }
            return Map.of("wildcard", Map.of(keywordPath(propertyPath), options));
        }

        @Nullable
        private Object value(Expression<?> expression, @Nullable PersistentPropertyPath propertyPath) {
            if (expression instanceof BindingParameter parameter) {
                return bindings.placeholder(parameter, propertyPath, null);
            }
            return literal(expression);
        }

        /**
         * The value of a document id: the {@code ids} query takes the ids as JSON strings, so a numeric id literal
         * is written as its string form and a bound one is converted when it is bound.
         */
        @Nullable
        private Object idValue(Expression<?> expression) {
            if (expression instanceof BindingParameter parameter) {
                return bindings.placeholder(parameter, null, ID_HINT);
            }
            Object literal = literal(expression);
            return literal == null ? null : String.valueOf(literal);
        }

        /** A literal that the query cannot express as null, such as an id or a pattern. */
        private static Object requireValue(@Nullable Object value, Expression<?> expression) {
            if (value == null) {
                throw new IllegalArgumentException("A null literal is not supported here by document search stores: " + expression + "; use an IS NULL predicate");
            }
            return value;
        }

        @Nullable
        private Object literal(Expression<?> expression) {
            if (expression instanceof LiteralExpression<?> literal) {
                return literal.getValue();
            }
            throw new UnsupportedOperationException("Expression " + expression + " is not supported by document search stores");
        }

        /** A value rather than a property of the document: a bound parameter or a literal. */
        private static boolean isConstant(Expression<?> expression) {
            return expression instanceof BindingParameter || expression instanceof LiteralExpression<?>;
        }

        private boolean isIdentity(PersistentPropertyPath propertyPath) {
            return propertyPath.getAssociations().isEmpty() && entity.hasIdentity() && entity.getIdentity() == propertyPath.getProperty();
        }

        private io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> requireProperty(Expression<?> expression) {
            if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> propertyPath) {
                return propertyPath;
            }
            if (expression instanceof PersistentEntityRoot<?> root) {
                return CriteriaUtils.requireProperty(root.id());
            }
            throw new IllegalStateException("Expected a property expression, got: " + expression);
        }
    }
}
