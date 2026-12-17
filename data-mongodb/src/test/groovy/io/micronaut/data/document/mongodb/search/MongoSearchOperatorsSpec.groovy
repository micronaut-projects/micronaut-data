package io.micronaut.data.document.mongodb.search

import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.mongodb.operations.MongoSearchOperators
import spock.lang.Specification

class MongoSearchOperatorsSpec extends Specification {

    private static String render(String query, MatchMode mode, List<String> paths = ["title", "body"], Map<String, Number> boosts = [:]) {
        MongoSearchOperators.render(query, mode, paths, boosts).toJson()
    }

    void "any-term queries become should clauses and negations mustNot clauses"() {
        expect:
        render("coffee", MatchMode.ANY) == '{"text": {"query": "coffee", "path": ["title", "body"]}}'
        render("coffee tea", MatchMode.ANY) == '{"compound": {"should": [{"text": {"query": "coffee", "path": ["title", "body"]}}, {"text": {"query": "tea", "path": ["title", "body"]}}], "minimumShouldMatch": 1}}'
        render("coffee -cake", MatchMode.ANY) == '{"compound": {"should": [{"text": {"query": "coffee", "path": ["title", "body"]}}], "minimumShouldMatch": 1, "mustNot": [{"text": {"query": "cake", "path": ["title", "body"]}}]}}'
        render('"ken burns" tea', MatchMode.ANY) == '{"compound": {"should": [{"phrase": {"query": "ken burns", "path": ["title", "body"]}}, {"text": {"query": "tea", "path": ["title", "body"]}}], "minimumShouldMatch": 1}}'
    }

    void "a native query string searches every path"() {
        expect:
        render("coffee AND NOT cake", MatchMode.NATIVE, ["title"]) == '{"queryString": {"defaultPath": "title", "query": "coffee AND NOT cake"}}'
        render("coffee", MatchMode.NATIVE) == '{"compound": {"should": [{"queryString": {"defaultPath": "title", "query": "coffee"}}, {"queryString": {"defaultPath": "body", "query": "coffee"}}], "minimumShouldMatch": 1}}'
    }

    void "a native query string carries the boost of each path"() {
        expect:
        render("coffee", MatchMode.NATIVE, ["title", "body"], [title: 10, body: 2.5d]) == '{"compound": {"should": [{"queryString": {"defaultPath": "title", "query": "coffee", "score": {"boost": {"value": 10.0}}}}, {"queryString": {"defaultPath": "body", "query": "coffee", "score": {"boost": {"value": 2.5}}}}], "minimumShouldMatch": 1}}'
        render("coffee", MatchMode.NATIVE, ["title"], [title: 1]) == '{"queryString": {"defaultPath": "title", "query": "coffee"}}'
    }

    void "all-terms queries become must clauses"() {
        expect:
        render("coffee tea", MatchMode.ALL) == '{"compound": {"must": [{"text": {"query": "coffee", "path": ["title", "body"]}}, {"text": {"query": "tea", "path": ["title", "body"]}}]}}'
    }

    void "prefix queries require every term, and every word of a phrase being typed"() {
        expect:
        render("micronaut da", MatchMode.PREFIX, ["title"]) == '{"compound": {"must": [{"wildcard": {"query": "micronaut*", "path": "title", "allowAnalyzedField": true}}, {"wildcard": {"query": "da*", "path": "title", "allowAnalyzedField": true}}]}}'
        render('"micronaut da', MatchMode.PREFIX, ["title"]) == '{"compound": {"must": [{"wildcard": {"query": "micronaut*", "path": "title", "allowAnalyzedField": true}}, {"wildcard": {"query": "da*", "path": "title", "allowAnalyzedField": true}}]}}'
    }

    void "OR groups become should clauses of an outer compound"() {
        expect:
        render("coffee tea OR cake", MatchMode.ALL) == '{"compound": {"should": [{"compound": {"must": [{"text": {"query": "coffee", "path": ["title", "body"]}}, {"text": {"query": "tea", "path": ["title", "body"]}}]}}, {"text": {"query": "cake", "path": ["title", "body"]}}], "minimumShouldMatch": 1}}'
    }

    void "phrase, prefix and fuzzy modes pick the operator"() {
        expect:
        render("fat rats", MatchMode.PHRASE) == '{"phrase": {"query": "fat rats", "path": ["title", "body"]}}'
        render("Mic", MatchMode.PREFIX, ["title"]) == '{"wildcard": {"query": "mic*", "path": "title", "allowAnalyzedField": true}}'
        render("coffe", MatchMode.FUZZY, ["title"]) == '{"text": {"query": "coffe", "path": "title", "fuzzy": {"maxEdits": 1}}}'
        MongoSearchOperators.render("coffe", MatchMode.FUZZY, ["title"], [:], 2).toJson() == '{"text": {"query": "coffe", "path": "title", "fuzzy": {"maxEdits": 2}}}'
    }

    void "weighted paths are searched by separate boosted operators"() {
        expect:
        render("coffee", MatchMode.ANY, ["title", "body"], [title: 10]) == '{"compound": {"should": [{"text": {"query": "coffee", "path": "title", "score": {"boost": {"value": 10.0}}}}, {"text": {"query": "coffee", "path": "body"}}], "minimumShouldMatch": 1}}'
    }

    void "an empty query matches nothing"() {
        expect:
        render("", MatchMode.ANY).contains("mustNot")
        render(null, MatchMode.ANY).contains("mustNot")
        render("", MatchMode.ANY) == '{"compound": {"must": [{"exists": {"path": "title"}}], "mustNot": [{"exists": {"path": "title"}}]}}'
    }

    void "an alternative made only of negated terms matches nothing"() {
        expect:
        render("-cake", MatchMode.ANY) == render("", MatchMode.ANY)
        render("-cake -tea", MatchMode.ALL) == render("", MatchMode.ALL)
        render("coffee OR -cake", MatchMode.ANY) == '{"text": {"query": "coffee", "path": ["title", "body"]}}'
    }

    void "prefix phrases collapse consecutive spaces and canonical boosts group equal numbers"() {
        expect:
        render('"micronaut   da', MatchMode.PREFIX, ["title"]) == render("micronaut da", MatchMode.PREFIX, ["title"])
        render("coffee", MatchMode.ANY, ["title", "body"], [title: 1, body: 1.0d]) == '{"text": {"query": "coffee", "path": ["title", "body"]}}'
    }

    void "non-positive or non-finite field boosts are rejected"() {
        when:
        MongoSearchOperators.render("coffee", MatchMode.ANY, ["title"], [title: boost])

        then:
        thrown(IllegalArgumentException)

        where:
        boost << [0, -1.5d, Double.NaN, Double.POSITIVE_INFINITY]
    }
}
