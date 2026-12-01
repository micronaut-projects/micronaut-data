package io.micronaut.data.model.search

import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import jakarta.persistence.criteria.Expression
import spock.lang.Specification

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

/**
 * The full-text search methods added to {@link PersistentEntityCriteriaBuilder} in 5.3.0 have default
 * implementations, so a criteria builder written against an earlier release still compiles and links.
 */
class CriteriaBuilderTextSearchDefaultsSpec extends Specification {

    void "every full-text search method of the criteria builder is a default method"() {
        given:
        def methods = PersistentEntityCriteriaBuilder.declaredMethods.findAll {
            it.name in ['textMatch', 'searchScore', 'searchHighlight']
        }

        expect:
        methods.size() == 7
        methods.every { it.isDefault() }
    }

    void "a criteria builder without full-text search support reports it as unsupported"() {
        given: 'a builder implementing none of the search methods itself'
        InvocationHandler handler = { proxy, method, args -> InvocationHandler.invokeDefault(proxy, method, args) }
        def cb = (PersistentEntityCriteriaBuilder) Proxy.newProxyInstance(getClass().classLoader, [PersistentEntityCriteriaBuilder] as Class[], handler)
        def field = Stub(Expression)
        def query = Stub(Expression)

        when:
        call.call(cb, field, query)

        then:
        def e = thrown(UnsupportedOperationException)
        e.message == "Full-text search is not supported by this criteria builder."

        where:
        call << [
                { PersistentEntityCriteriaBuilder b, Expression f, Expression q -> b.textMatch(f, q, MatchMode.ANY) },
                { PersistentEntityCriteriaBuilder b, Expression f, Expression q -> b.textMatch([f], q, MatchMode.ANY) },
                { PersistentEntityCriteriaBuilder b, Expression f, Expression q -> b.searchScore([f], q, MatchMode.ANY) },
                { PersistentEntityCriteriaBuilder b, Expression f, Expression q -> b.searchHighlight(f, q, MatchMode.ANY) },
                { PersistentEntityCriteriaBuilder b, Expression f, Expression q -> b.textMatch([f], q, MatchMode.ANY, TextMatchOptions.NONE) },
        ]
    }
}
