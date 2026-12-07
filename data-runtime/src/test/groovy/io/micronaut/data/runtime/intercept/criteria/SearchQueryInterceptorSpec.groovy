package io.micronaut.data.runtime.intercept.criteria

import io.micronaut.aop.MethodInvocationContext
import io.micronaut.context.ApplicationContext
import io.micronaut.core.annotation.AnnotationClassValue
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.convert.value.MutableConvertibleValuesMap
import io.micronaut.core.type.ReturnType
import io.micronaut.core.type.MutableArgumentValue
import io.micronaut.data.annotation.Repository
import io.micronaut.data.annotation.TypeRole
import io.micronaut.data.model.CursoredPageable
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.data.annotation.RepositoryConfiguration
import io.micronaut.data.intercept.RepositoryMethodKey
import io.micronaut.data.intercept.annotation.DataMethod
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.model.runtime.PreparedQuery
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.runtime.StoredQuery
import io.micronaut.data.model.search.SearchQuery
import io.micronaut.data.model.search.UnsupportedSearchFeatureException
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.vector.search.Score
import io.micronaut.data.model.search.SearchResult
import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.operations.CriteriaRepositoryOperations
import io.micronaut.data.operations.RepositoryOperations
import io.micronaut.data.operations.async.AsyncCapableRepository
import io.micronaut.data.operations.async.AsyncRepositoryOperations
import io.micronaut.core.type.Argument
import io.micronaut.data.operations.reactive.ReactiveCapableRepository
import io.micronaut.data.operations.reactive.ReactiveRepositoryOperations
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder
import io.micronaut.data.runtime.criteria.SearchCompositeArticle
import io.micronaut.data.runtime.criteria.SearchVectorArticle
import io.micronaut.data.runtime.intercept.criteria.async.SearchQueryAsyncInterceptor
import io.micronaut.data.runtime.intercept.criteria.reactive.SearchQueryReactiveInterceptor
import io.micronaut.data.runtime.query.PreparedQueryResolver
import io.micronaut.inject.ExecutableMethod
import io.micronaut.inject.annotation.MutableAnnotationMetadata
import jakarta.persistence.criteria.CriteriaBuilder
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException

/**
 * Drives the hybrid path of the blocking, reactive and async {@code search(SearchQuery)} interceptors
 * against a PostgreSQL query builder and stubbed operations, so the failure handling of the vector
 * ranking and the fusion are checked without a database.
 */
class SearchQueryInterceptorSpec extends Specification {

    static final Vector QUERY_VECTOR = Vector.of([1f, 0f, 0f] as float[])
    static final String VECTOR_OPERATOR = ' <=> '

    RuntimeEntityRegistry registry = Stub(RuntimeEntityRegistry) {
        getEntity(_) >> { Class type -> new RuntimePersistentEntity<Object>(type) }
    }
    List<String> renderedQueries = []
    List<String> executedQueries = []
    Closure<Object> onRender = { String query -> null }
    Closure<Object> onExecute = { String query -> SearchResults.of(List.of()) }

    boolean nativeFusion = false
    List<Throwable> nativeFailures = []
    TestOperations operations = stubOperations(TestOperations)

    private <T extends TestOperations> T stubOperations(Class<T> operationsType) {
        return Stub(operationsType) {
            getApplicationContext() >> Stub(ApplicationContext) {
                getBean(RuntimeCriteriaBuilder) >> new RuntimeCriteriaBuilder(registry)
            }
            getConversionService() >> ConversionService.SHARED
            getEntity(_) >> { Class type -> new RuntimePersistentEntity<Object>(type) }
            resolveQuery(_, _, _) >> { MethodInvocationContext context, StoredQuery storedQuery, pageable ->
                renderedQueries << storedQuery.query
                onRender.call(storedQuery.query)
                return Stub(PreparedQuery) { getQuery() >> storedQuery.query }
            }
            findOne(_ as PreparedQuery) >> { PreparedQuery preparedQuery -> execute(preparedQuery) }
            reactive() >> Stub(ReactiveRepositoryOperations) {
                findOne(_ as PreparedQuery) >> { PreparedQuery preparedQuery -> executeReactive(preparedQuery) }
                findAll(_ as PreparedQuery) >> { PreparedQuery preparedQuery -> Flux.from(executeReactive(preparedQuery)) }
            }
            async() >> Stub(AsyncRepositoryOperations) {
                findOne(_ as PreparedQuery) >> { PreparedQuery preparedQuery -> executeAsync(preparedQuery) }
            }
            if (NativeHybridSearch.isAssignableFrom(operationsType)) {
                supportsNativeHybridSearch(_, _) >> { nativeFusion }
                nativeHybridSearchUnavailable(_) >> { Throwable failure -> nativeFailures << failure; true }
            }
        }
    }

    void "a #variant hybrid search falls back to fusing in memory when the native query fails to render"() {
        given:
        operations = stubOperations(NativeTestOperations)
        nativeFusion = true
        def failure = new UnsupportedOperationException("no native fusion")
        onRender = { String query -> if (renderedQueries.size() == 1) { throw failure } }

        when:
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).build(), Pageable.from(0, 10))

        then:
        results.results().isEmpty()
        nativeFailures.size() == 1
        nativeFailures[0].is(failure) || nativeFailures[0].cause.is(failure)
        executedQueries.size() == 2
        executedQueries[1].contains(VECTOR_OPERATOR)

        where:
        variant << Variant.values()
    }

    void "a #variant hybrid search is fused in memory when the native query cannot carry #feature"() {
        given:
        operations = stubOperations(NativeTestOperations)
        nativeFusion = true

        when:
        search(variant, searchQuery, Pageable.from(0, 10))

        then: 'the text and the vector ranking run, never the natively fused query'
        executedQueries.size() == 2
        nativeFailures.isEmpty()

        where:
        [variant, feature, searchQuery] << [Variant.values(), [
                ['its rank constant', SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).rankConstant(10).build()],
                ['its highlights', SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).highlight("title").build()],
        ]].combinations().collect { [it[0], it[1][0], it[1][1]] }
    }

    void "a #variant search whose operations use another criteria builder is reported as unsupported"() {
        given:
        operations = Stub(CriteriaTestOperations) {
            getCriteriaBuilder() >> Stub(CriteriaBuilder)
            getEntity(_) >> { Class type -> new RuntimePersistentEntity<Object>(type) }
            getConversionService() >> ConversionService.SHARED
        }

        when:
        search(variant, SearchQuery.of("coffee"))

        then:
        def e = thrown(UnsupportedOperationException)
        e.message.contains("search(SearchQuery) is not supported by")

        where:
        variant << Variant.values()
    }

    void "a #variant text search breaks equal scores by the identity"() {
        when:
        search(variant, SearchQuery.of("coffee"), Pageable.from(0, 10))

        then:
        executedQueries.size() == 1
        executedQueries[0].contains(' DESC,search_vector_article_."id" ASC')

        where:
        variant << Variant.values()
    }

    void "a #variant hybrid search does not run the ranking of weight 0"() {
        given:
        def text = ["A", "B"].collect { article((long) it.charAt(0), it) }
        def vector = ["C", "B"].collect { article((long) it.charAt(0), it) }
        onExecute = { String query -> query.contains(VECTOR_OPERATOR) ? window(query, vector) : window(query, text) }

        when:
        def results = search(variant, weight(SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR)).build(), Pageable.from(0, 10))

        then:
        executedQueries.size() == 1
        executedQueries[0].contains(VECTOR_OPERATOR) == vectorRuns
        results.results()*.entity()*.title == titles
        results.totalHits() == 2

        where:
        [variant, weights] << [Variant.values(), [
                [{ it.textWeight(0) }, true, ["C", "B"]],
                [{ it.vectorWeight(0) }, false, ["A", "B"]],
        ]].combinations()
        weight = weights[0]
        vectorRuns = weights[1]
        titles = weights[2]
    }

    void "a #variant hybrid search of weight 0 still highlights its page"() {
        given:
        def text = [article(1L, "A")]
        onExecute = { String query ->
            if (query.contains('ts_headline')) {
                return SearchResults.of([SearchResult.of(text[0], new Score(1d), [title: ["<em>A</em>"]])])
            }
            return window(query, text)
        }

        when:
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).textWeight(0).highlight("title").build(), Pageable.from(0, 1))

        then: 'the vector ranking and the highlights of the page run, the text window does not'
        executedQueries.size() == 2
        executedQueries[0].contains(VECTOR_OPERATOR)
        executedQueries[1].contains('ts_headline')
        results.results()[0].highlights() == [title: ["<em>A</em>"]]

        where:
        variant << Variant.values()
    }

    void "a #variant hybrid search highlighting the declared fields of an entity without highlightable fields runs no highlight query"() {
        given:
        def text = [article(1L, "A")]
        onExecute = { String query -> window(query, text) }

        when:
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).highlight().build(), Pageable.from(0, 1))

        then:
        executedQueries.size() == 2
        executedQueries.every { !it.contains('ts_headline') }
        results.results()*.entity()*.title == ["A"]

        where:
        variant << Variant.values()
    }

    void "a #variant hybrid search queries the text and the vector ranking"() {
        when:
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).build())

        then:
        results.results().isEmpty()
        executedQueries.size() == 2
        executedQueries[1].contains(VECTOR_OPERATOR)

        where:
        variant << Variant.values()
    }

    void "a #variant search of a store that cannot render the vector score reports an unsupported hybrid search"() {
        given:
        def failure = new IllegalStateException("Vector similarity queries are not supported")
        onRender = { String query -> if (query.contains(VECTOR_OPERATOR)) { throw failure } }

        when:
        search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).build())

        then:
        def e = thrown(UnsupportedSearchFeatureException)
        e.cause.is(failure)
        executedQueries.isEmpty()

        where:
        variant << Variant.values()
    }

    void "a failure while the #variant vector query runs is not relabelled as an unsupported hybrid search"() {
        given:
        onExecute = { String query ->
            if (query.contains(VECTOR_OPERATOR)) {
                throw new IllegalStateException("row mapping failed")
            }
            return SearchResults.of(List.of())
        }

        when:
        search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).build())

        then:
        def e = thrown(IllegalStateException)
        e.message == "row mapping failed"

        where:
        variant << Variant.values()
    }

    void "a #variant search rejects a vector property that holds no vector before the vector query runs"() {
        when:
        search(variant, SearchQuery.builder("coffee").vector("title", QUERY_VECTOR).build())

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("Property 'title' of entity SearchVectorArticle is not a Vector property")
        // the text query runs neither
        executedQueries.isEmpty()

        where:
        variant << Variant.values()
    }

    void "a #variant hybrid search fuses both rankings, keeps the text highlights and applies minScore"() {
        given:
        def a = article(1L, "a")
        def b = article(2L, "b")
        def c = article(3L, "c")
        def highlights = [title: ["<em>coffee</em>"]]
        onExecute = { String query ->
            if (query.contains(VECTOR_OPERATOR)) {
                return SearchResults.of([SearchResult.of(b, new Score(0.1d)), SearchResult.of(c, new Score(0.2d))])
            }
            return SearchResults.of([SearchResult.of(a, new Score(2d), highlights), SearchResult.of(b, new Score(1d), Map.of())])
        }

        when: 'a scores 1/61, b 1/62 + 1/61 and c 1/62, below the minimum score'
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).minScore(1d / 61.5d).build())

        then:
        results.results()*.entity()*.title == ["b", "a"]
        Math.abs(results.results()[0].score().value() - (1d / 62 + 1d / 61)) < 1e-12
        Math.abs(results.results()[1].score().value() - 1d / 61) < 1e-12
        results.results()[1].highlights() == highlights
        results.totalHits() == 2

        where:
        variant << Variant.values()
    }

    void "every page of a #variant hybrid search is cut from the same fused ranking"() {
        given:
        def text = ["A", "B", "E", "F"].collect { article((long) it.charAt(0), it) }
        def vector = ["C", "D", "E", "F"].collect { article((long) it.charAt(0), it) }
        onExecute = { String query -> query.contains(VECTOR_OPERATOR) ? window(query, vector) : window(query, text) }
        def searchQuery = SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).candidates(2).build()

        when:
        def pages = (0..2).collect { search(variant, searchQuery, Pageable.from(it, 2)) }

        then: "both rankings fetch the candidate window whatever the page"
        executedQueries.every { it.contains('LIMIT 2') }
        pages*.results()*.collect { it.entity().title } == [["A", "C"], ["B", "D"], []]
        pages*.totalHits() == [4L, 4L, 4L]

        where:
        variant << Variant.values()
    }

    void "hits of an entity with two identifiers are merged by both values in a #variant hybrid search"() {
        given:
        onExecute = { String query ->
            // the vector ranking returns copies, so only the identifiers can merge the rows
            query.contains(VECTOR_OPERATOR)
                ? SearchResults.of([hit(new SearchCompositeArticle(1L, 2L, "second")), hit(new SearchCompositeArticle(1L, 1L, "first"))])
                : SearchResults.of([hit(new SearchCompositeArticle(1L, 1L, "first")), hit(new SearchCompositeArticle(1L, 2L, "second"))])
        }

        when:
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).build(), Pageable.UNPAGED, SearchCompositeArticle)

        then:
        results.results()*.entity()*.title as Set == ["first", "second"] as Set
        results.totalHits() == 2

        where:
        variant << Variant.values()
    }

    void "a large rank constant does not drop hits"() {
        given:
        def hits = SearchResults.of([hit(article(1L, "A")), hit(article(2L, "B"))])
        onExecute = { String query -> hits }

        when:
        def results = search(Variant.BLOCKING, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).rankConstant(rankConstant).build())

        then:
        results.results()*.entity()*.title == ["A", "B"]

        where:
        rankConstant << [60, Integer.MAX_VALUE - 1, Integer.MAX_VALUE]
    }

    void "the highlights of a #variant hybrid search are computed for the hits of the page only"() {
        given:
        def text = ["A", "B", "C"].collect { article((long) it.charAt(0), it) }
        onExecute = { String query ->
            if (query.contains(VECTOR_OPERATOR)) {
                return SearchResults.of([])
            }
            if (query.contains('ts_headline')) {
                return SearchResults.of([SearchResult.of(text[0], new Score(1d), [title: ["<em>A</em>"]])])
            }
            return window(query, text)
        }

        when:
        def results = search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).highlight("title").build(), Pageable.from(0, 1))

        then: "the window is fetched without highlights, and one query highlights the page"
        executedQueries.size() == 3
        !executedQueries[0].contains('ts_headline')
        executedQueries[2].contains('ts_headline')
        executedQueries[2].contains(' IN (')
        results.results()*.entity()*.title == ["A"]
        results.results()[0].highlights() == [title: ["<em>A</em>"]]
        results.totalHits() == 3

        where:
        variant << Variant.values()
    }

    void "an unpaged #variant hybrid search highlights the text window"() {
        given:
        onExecute = { String query -> SearchResults.of([]) }

        when:
        search(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).highlight("title").build())

        then:
        executedQueries.size() == 2
        executedQueries[0].contains('ts_headline')

        where:
        variant << Variant.values()
    }

    void "a #variant text search rejects an unsorted cursored page"() {
        when:
        search(variant, SearchQuery.of("coffee"), CursoredPageable.from(2, Sort.UNSORTED))

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("cannot be paged with an unsorted cursor")
        executedQueries.isEmpty()

        where:
        variant << Variant.values()
    }

    void "a #variant countHits(SearchQuery) counts text matches with minScore"() {
        given:
        onExecute = { String query -> 7L }

        when:
        def count = countHits(variant, SearchQuery.builder("coffee").fields("title").minScore(0.5d).build())

        then:
        count == 7L
        executedQueries.size() == 1
        executedQueries[0].contains('COUNT(')
        executedQueries[0].contains('ts_rank_cd(')

        where:
        variant << Variant.values()
    }

    void "a reactive countHits(SearchQuery) declared as Mono<Integer> emits an Integer"() {
        given:
        onExecute = { String query -> 7L }
        def metadata = new MutableAnnotationMetadata()
        metadata.addDeclaredAnnotation(RepositoryConfiguration.name, [queryBuilder: new AnnotationClassValue<>(SqlQueryBuilder)])
        metadata.addDeclaredAnnotation(Repository.name, [dialect: "POSTGRES"])
        metadata.addDeclaredAnnotation(DataMethod.NAME, [(DataMethod.META_MEMBER_ROOT_ENTITY)   : new AnnotationClassValue<>(SearchVectorArticle),
                                                         (DataMethod.META_MEMBER_OPERATION_TYPE): DataMethod.OperationType.COUNT])
        Map<String, Object> attributes = [:]
        MethodInvocationContext<Object, Object> context = [
                getAnnotationMetadata: { -> metadata },
                getParameterValues   : { -> [SearchQuery.builder("coffee").fields("title").build()] as Object[] },
                getParameters        : { -> [:] },
                getExecutableMethod  : { -> Stub(ExecutableMethod) },
                getName              : { -> "countHits" },
                getReturnType        : { -> Stub(ReturnType) {
                    getType() >> Mono
                    getFirstTypeVariable() >> Optional.of(Argument.of(Integer))
                } },
                getAttributes        : { -> new MutableConvertibleValuesMap<Object>(attributes) },
                setAttribute         : { CharSequence name, Object value -> attributes[name.toString()] = value; null },
        ] as MethodInvocationContext

        when:
        Integer count = ((Mono<Integer>) new SearchQueryReactiveInterceptor(operations).intercept(new RepositoryMethodKey(this, Stub(ExecutableMethod)), context)).block()

        then:
        count == 7
    }

    void "a #variant countHits(SearchQuery) for a hybrid query returns totalHits"() {
        given:
        def docs = ["A", "B", "C"].collect { article((long) it.charAt(0), it) }
        onExecute = { String query ->
            if (query.contains(VECTOR_OPERATOR)) {
                return SearchResults.of([hit(docs[2])])
            }
            return SearchResults.of([hit(docs[0]), hit(docs[1])])
        }

        when:
        def count = countHits(variant, SearchQuery.builder("coffee").vector("embedding", QUERY_VECTOR).build())

        then:
        count == 3L

        where:
        variant << Variant.values()
    }

    private static SearchResult<Object> hit(Object entity) {
        return SearchResult.of(entity, new Score(1d))
    }

    /** The hits a query limited by its LIMIT clause returns. */
    private static SearchResults<Object> window(String query, List<SearchVectorArticle> ranking) {
        def matcher = query =~ /LIMIT (\d+)/
        int limit = matcher.find() ? Integer.parseInt(matcher.group(1)) : ranking.size()
        return SearchResults.of(ranking.take(limit).collect { hit(it) })
    }

    private Object execute(PreparedQuery preparedQuery) {
        executedQueries << preparedQuery.query
        return onExecute.call(preparedQuery.query)
    }

    private Mono<Object> executeReactive(PreparedQuery preparedQuery) {
        return Mono.fromCallable { execute(preparedQuery) }
    }

    private CompletableFuture<Object> executeAsync(PreparedQuery preparedQuery) {
        try {
            return CompletableFuture.completedFuture(execute(preparedQuery))
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e)
        }
    }

    private static SearchVectorArticle article(Long id, String title) {
        def article = new SearchVectorArticle()
        article.id = id
        article.title = title
        return article
    }

    private long countHits(Variant variant, SearchQuery searchQuery, Class<?> entity = SearchVectorArticle) {
        def metadata = new MutableAnnotationMetadata()
        metadata.addDeclaredAnnotation(RepositoryConfiguration.name, [queryBuilder: new AnnotationClassValue<>(SqlQueryBuilder)])
        metadata.addDeclaredAnnotation(Repository.name, [dialect: "POSTGRES"])
        metadata.addDeclaredAnnotation(DataMethod.NAME, [(DataMethod.META_MEMBER_ROOT_ENTITY)   : new AnnotationClassValue<>(entity),
                                                         (DataMethod.META_MEMBER_OPERATION_TYPE): DataMethod.OperationType.COUNT])
        Map<String, Object> attributes = [:]
        MethodInvocationContext<Object, Object> context = [
                getAnnotationMetadata: { -> metadata },
                getParameterValues   : { -> [searchQuery] as Object[] },
                getParameters        : { -> [:] },
                getExecutableMethod  : { -> Stub(ExecutableMethod) },
                getName              : { -> "countHits" },
                getReturnType        : { -> Stub(ReturnType) { getType() >> (variant == Variant.REACTIVE ? Mono : Long) } },
                getAttributes        : { -> new MutableConvertibleValuesMap<Object>(attributes) },
                setAttribute         : { CharSequence name, Object value -> attributes[name.toString()] = value; null },
        ] as MethodInvocationContext
        def key = new RepositoryMethodKey(this, Stub(ExecutableMethod))
        switch (variant) {
            case Variant.REACTIVE:
                return ((Mono<Long>) new SearchQueryReactiveInterceptor(operations).intercept(key, context)).block()
            case Variant.ASYNC:
                return unwrapFuture((CompletableFuture<Long>) new SearchQueryAsyncInterceptor(operations).intercept(key, context))
            default:
                return (Long) new SearchQueryInterceptor(operations).intercept(key, context)
        }
    }

    private static <T> T unwrapFuture(CompletableFuture<T> future) {
        try {
            return future.get()
        } catch (ExecutionException | CompletionException e) {
            throw e.cause
        }
    }

    private SearchResults<Object> search(Variant variant, SearchQuery searchQuery, Pageable pageable = Pageable.UNPAGED, Class<?> entity = SearchVectorArticle) {
        def metadata = new MutableAnnotationMetadata()
        metadata.addDeclaredAnnotation(RepositoryConfiguration.name, [queryBuilder: new AnnotationClassValue<>(SqlQueryBuilder)])
        metadata.addDeclaredAnnotation(Repository.name, [dialect: "POSTGRES"])
        metadata.addDeclaredAnnotation(DataMethod.NAME, [(DataMethod.META_MEMBER_ROOT_ENTITY): new AnnotationClassValue<>(entity),
                                                         (TypeRole.PAGEABLE)                 : "pageable"])
        def pageableArgument = Stub(MutableArgumentValue) { getValue() >> pageable }
        Map<String, Object> attributes = [:]
        // a map proxy keeps the default annotation methods, which read the metadata above
        MethodInvocationContext<Object, Object> context = [
                getAnnotationMetadata: { -> metadata },
                getParameterValues   : { -> [searchQuery, pageable] as Object[] },
                getParameters        : { -> [pageable: pageableArgument] },
                getExecutableMethod  : { -> Stub(ExecutableMethod) },
                getName              : { -> "search" },
                getReturnType        : { -> Stub(ReturnType) { getType() >> Mono } },
                getAttributes        : { -> new MutableConvertibleValuesMap<Object>(attributes) },
                setAttribute         : { CharSequence name, Object value -> attributes[name.toString()] = value; null },
        ] as MethodInvocationContext
        def key = new RepositoryMethodKey(this, Stub(ExecutableMethod))
        switch (variant) {
            case Variant.REACTIVE:
                return ((Mono<SearchResults<Object>>) new SearchQueryReactiveInterceptor(operations).intercept(key, context)).block()
            case Variant.ASYNC:
                return unwrap((CompletableFuture<SearchResults<Object>>) new SearchQueryAsyncInterceptor(operations).intercept(key, context))
            default:
                return (SearchResults<Object>) new SearchQueryInterceptor(operations).intercept(key, context)
        }
    }

    private static SearchResults<Object> unwrap(CompletableFuture<SearchResults<Object>> future) {
        try {
            return future.get()
        } catch (ExecutionException | CompletionException e) {
            throw e.cause
        }
    }

    enum Variant {
        BLOCKING, REACTIVE, ASYNC
    }

    interface TestOperations extends RepositoryOperations, PreparedQueryResolver, ReactiveCapableRepository, AsyncCapableRepository {
    }

    interface NativeTestOperations extends TestOperations, NativeHybridSearch {
    }

    interface CriteriaTestOperations extends TestOperations, CriteriaRepositoryOperations {
    }
}
