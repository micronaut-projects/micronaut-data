package io.micronaut.data.model.query.builder.sql

import io.micronaut.data.annotation.search.SearchWeight
import io.micronaut.data.model.search.SearchCapability
import spock.lang.Specification

class TextSearchDialectSpec extends Specification {

    void "a boost renders as a plain SQL literal"() {
        expect:
        TextSearchDialect.factor(boost) == literal

        where:
        boost                | literal
        2d                   | "2"
        2.5d                 | "2.5"
        0.0000001d           | "0.0000001"
        1e20d                | "100000000000000000000"
        Math.pow(2, 63)      | "9223372036854776000"
    }

    void "the PostgreSQL index uses the entity language without a language column"() {
        given:
        def dialect = TextSearchDialect.forDialect(Dialect.POSTGRES)
        def columns = [new TextSearchDialect.SearchColumn("title", SearchWeight.HIGH), new TextSearchDialect.SearchColumn("body", null)]

        expect:
        dialect.buildSearchIndex("idx_book_search", "book", columns, "english") ==
            dialect.buildSearchIndex("idx_book_search", "book", columns, "english", null)
        dialect.buildSearchIndex("idx_book_search", "book", columns, "english")[0].contains("to_tsvector('english',")
    }

    void "a language column selects the PostgreSQL configuration per row"() {
        given:
        def dialect = TextSearchDialect.forDialect(Dialect.POSTGRES)
        def columns = [new TextSearchDialect.SearchColumn("title", null)]

        expect:
        dialect.buildSearchIndex("idx_book_search", "book", columns, "english", "lang").last()
            .contains("to_tsvector(mn_regconfig(coalesce(lang,'english')),")
    }

    void "a target without a language column"() {
        expect:
        new TextSearchDialect.Target("data", "b") == new TextSearchDialect.Target("data", "b", null)
        TextSearchDialect.Target.RELATIONAL.languageColumn() == null
    }

    void "each dialect reports the search features it honours"() {
        expect:
        TextSearchDialect.forDialect(Dialect.POSTGRES).capabilities() == EnumSet.of(SearchCapability.PHRASE, SearchCapability.PREFIX,
            SearchCapability.FUZZY, SearchCapability.FIELD_SCOPE, SearchCapability.HIGHLIGHT, SearchCapability.LANGUAGE_OVERRIDE,
            SearchCapability.MIN_SCORE, SearchCapability.VECTOR, SearchCapability.HYBRID)
        TextSearchDialect.forDialect(Dialect.ORACLE).capabilities() == EnumSet.of(SearchCapability.PHRASE, SearchCapability.PREFIX,
            SearchCapability.FUZZY, SearchCapability.FIELD_SCOPE, SearchCapability.BOOST, SearchCapability.HIGHLIGHT,
            SearchCapability.MIN_SCORE, SearchCapability.VECTOR, SearchCapability.HYBRID)
        new TextSearchDialect() {
            @Override
            void appendTextMatch(StringBuilder query, List fields, jakarta.persistence.criteria.Expression queryExpression, io.micronaut.data.model.search.MatchMode mode,
                                 io.micronaut.data.model.search.TextMatchOptions options, TextSearchDialect.Target target,
                                 java.util.function.Consumer appendExpression, java.util.function.Function appendParameter) {
                // only capabilities() is under test
            }

            @Override
            void appendSearchScore(StringBuilder query, List fields, jakarta.persistence.criteria.Expression queryExpression, io.micronaut.data.model.search.MatchMode mode,
                                   io.micronaut.data.model.search.TextMatchOptions options, TextSearchDialect.Target target,
                                   java.util.function.Consumer appendExpression, java.util.function.Function appendParameter) {
                // only capabilities() is under test
            }

            @Override
            void appendSearchHighlight(StringBuilder query, jakarta.persistence.criteria.Expression field, jakarta.persistence.criteria.Expression queryExpression,
                                       io.micronaut.data.model.search.MatchMode mode, io.micronaut.data.model.search.TextMatchOptions options, TextSearchDialect.Target target,
                                       java.util.function.Consumer appendExpression, java.util.function.Function appendParameter) {
                // only capabilities() is under test
            }
        }.capabilities().isEmpty()
    }

    void "the PostgreSQL fuzzy match and the Oracle highlights need a database check"() {
        expect: "the pg_trgm extension"
        TextSearchDialect.forDialect(Dialect.POSTGRES).capabilityCheckQuery(SearchCapability.FUZZY) == "SELECT count(*) FROM pg_extension WHERE extname = 'pg_trgm'"
        TextSearchDialect.forDialect(Dialect.POSTGRES).capabilityCheckQuery(SearchCapability.FUZZY, "app") == "SELECT count(*) FROM pg_extension WHERE extname = 'pg_trgm'"
        TextSearchDialect.forDialect(Dialect.POSTGRES).capabilityCheckQuery(SearchCapability.PHRASE) == null
        TextSearchDialect.forDialect(Dialect.ORACLE).capabilityCheckQuery(SearchCapability.FUZZY, null) == null

        and: "the highlight policy of the session user, which cannot be checked in another schema"
        TextSearchDialect.forDialect(Dialect.ORACLE).capabilityCheckQuery(SearchCapability.HIGHLIGHT, null) == "SELECT count(*) FROM ctx_user_indexes WHERE idx_name = 'MN_SEARCH_POLICY'"
        TextSearchDialect.forDialect(Dialect.ORACLE).capabilityCheckQuery(SearchCapability.HIGHLIGHT, "APP") == null
    }

    void "a query language that is not a configuration name is rejected before it reaches the SQL"() {
        when:
        TextSearchDialect.resolveLanguage([], io.micronaut.data.model.search.TextMatchOptions.builder().language(language).build())

        then:
        thrown(IllegalArgumentException)

        where:
        language << ["english'", "english',title),'') OR 1=1 --", "en-US", "english;", "pg_catalog.", ".english", "a.b.c", "my-folding"]
    }

    void "a configuration name is accepted as the query language"() {
        expect:
        TextSearchDialect.resolveLanguage([], io.micronaut.data.model.search.TextMatchOptions.builder().language("german").build()) == "german"
        TextSearchDialect.resolveLanguage([], io.micronaut.data.model.search.TextMatchOptions.builder().language("pg_catalog.english").build()) == "pg_catalog.english"
        io.micronaut.data.model.search.SearchQuery.builder("x").language("simple").build().language == "simple"
    }

    void "the query builder leaves analyzer names to the document stores"() {
        expect:
        io.micronaut.data.model.search.SearchQuery.builder("x").language("my-folding").build().language == "my-folding"
    }
}
