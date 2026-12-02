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
package io.micronaut.data.processor.kotlin

import io.micronaut.annotation.processing.test.AbstractKotlinCompilerSpec
import io.micronaut.data.intercept.annotation.DataMethod
import io.micronaut.data.intercept.annotation.DataMethodQuery
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.search.SearchQuery
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import kotlin.coroutines.Continuation

import static io.micronaut.data.processor.visitors.TestUtils.getQuery

/**
 * Kotlin coroutine text search methods: a {@code suspend} function returning {@code SearchResults} is
 * scored and ordered like its blocking counterpart.
 */
class KotlinTextSearchSpec extends AbstractKotlinCompilerSpec {

    void "suspend SearchResults finders project the score and the highlights and order by the score"() {
        given:
        def repository = repository('''
    suspend fun searchByTitleSearch(q: String): SearchResults<Article>
''')
        def derived = method(repository, "searchByTitleSearch", String)
        def search = method(repository, "search", String)

        expect:
        getQuery(derived).contains(' AS mn_score')
        getQuery(derived).contains(' AS mn_hl_title')
        getQuery(derived).contains(' ORDER BY ts_rank_cd(')
        getQuery(search).contains(' AS mn_score')
        getQuery(search).contains(' ORDER BY ts_rank_cd(')
    }

    void "suspend search with a pageable leaves the score order to the runtime"() {
        given:
        def repository = repository('''
    suspend fun searchByTitleSearchAll(q: String, pageable: Pageable): SearchResults<Article>
''')
        def derived = method(repository, "searchByTitleSearchAll", String, Pageable)
        def search = method(repository, "search", String, Pageable)

        expect:
        getQuery(derived).contains(' AS mn_score')
        !getQuery(derived).contains('ORDER BY')
        derived.getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
        getQuery(search).contains(' AS mn_score')
        !getQuery(search).contains('ORDER BY')
        search.getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
    }

    void "suspend search(SearchQuery) uses the async search interceptor"() {
        given:
        def repository = repository('')

        expect:
        method(repository, "search", SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() ==
            "io.micronaut.data.runtime.intercept.criteria.async.SearchQueryAsyncInterceptor"
        method(repository, "countHits", SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() ==
            "io.micronaut.data.runtime.intercept.criteria.async.SearchQueryAsyncInterceptor"
    }

    void "a suspend SearchResults finder cannot fetch join a to-many association and take a Pageable"() {
        when:
        repository('''
    @Join("tags")
    suspend fun searchByTitleSearch(q: String, pageable: Pageable): SearchResults<Article>
''')

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A SearchResults text search cannot fetch join a to-many association and take a Pageable")
    }

    private static ExecutableMethod<?, ?> method(BeanDefinition<?> repository, String name, Class<?>... parameterTypes) {
        return repository.getRequiredMethod(name, (parameterTypes + [Continuation]) as Class[])
    }

    private BeanDefinition<?> repository(String methods) {
        return buildBeanDefinition('test.$ArticleRepository$Intercepted', """
package test

import io.micronaut.data.annotation.*
import io.micronaut.data.annotation.search.*
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.repository.kotlin.CoroutineSearchRepository

@MappedEntity
@Searchable
class Article {
    @field:Id @field:GeneratedValue var id: Long? = null
    @field:SearchField(highlightable = true) var title: String? = null
    @field:SearchField var body: String? = null
    @field:Relation(Relation.Kind.ONE_TO_MANY, mappedBy = "article") var tags: List<Tag>? = null
}

@MappedEntity
class Tag {
    @field:Id @field:GeneratedValue var id: Long? = null
    var name: String? = null
    @field:Relation(Relation.Kind.MANY_TO_ONE) var article: Article? = null
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface ArticleRepository : CoroutineSearchRepository<Article, Long> {
$methods
}
""")
    }
}
