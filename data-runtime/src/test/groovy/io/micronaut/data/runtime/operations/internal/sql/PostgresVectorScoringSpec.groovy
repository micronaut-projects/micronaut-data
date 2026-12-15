package io.micronaut.data.runtime.operations.internal.sql

import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport
import io.micronaut.data.model.vector.search.ScoringFunction
import spock.lang.Specification

class PostgresVectorScoringSpec extends Specification {

    def postgres = new VectorScoringDialectSupports.Postgres()

    void "Hamming and Jaccard distances are supported"() {
        expect:
        postgres.supportedScoringFunctions().containsAll([ScoringFunction.HAMMING, ScoringFunction.JACCARD])
    }

    void "the supported scoring functions are shared and unmodifiable"() {
        when:
        postgres.supportedScoringFunctions().add(ScoringFunction.L1_MANHATTAN)

        then:
        thrown(UnsupportedOperationException)
        postgres.supportedScoringFunctions().is(postgres.supportedScoringFunctions())
        !postgres.supportedScoringFunctions().contains(ScoringFunction.L1_MANHATTAN)
    }

    void "a binary vector query defaults to Hamming distance"() {
        expect:
        postgres.defaultScoringFunction('SELECT * FROM doc ORDER BY embedding <~> ? LIMIT 2') == ScoringFunction.HAMMING
        postgres.defaultScoringFunction('SELECT * FROM doc ORDER BY embedding <=> ? LIMIT 2') == ScoringFunction.COSINE
        VectorScoringDialectSupport.defaultScoringFunctionForQuery(Dialect.POSTGRES, 'embedding <~> ?') == ScoringFunction.HAMMING
    }

    void "the selected scoring function replaces the default operator"() {
        expect:
        postgres.adaptQueryForScoringFunction(query, selected) == adapted

        where:
        query            | selected                     | adapted
        'e <~> ? <= ?'   | ScoringFunction.JACCARD      | 'e <%> ? <= ?'
        'e <~> ? <= ?'   | ScoringFunction.HAMMING      | 'e <~> ? <= ?'
        'e <=> ? <= ?'   | ScoringFunction.L2_EUCLIDEAN | 'e <-> ? <= ?'
    }

    void "a binary scoring function is rejected for a numeric vector query"() {
        when:
        postgres.adaptQueryForScoringFunction('e <=> ? <= ?', selected)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("only supported for binary vectors")

        where:
        selected << [ScoringFunction.HAMMING, ScoringFunction.JACCARD]
    }

    void "the default binary scoring function is rejected for a query that also compares numeric vectors"() {
        given: "a query that defaults to Hamming distance for its bit vector"
        def query = 'e <=> ? <= ? AND f <~> ? <= ?'

        when:
        postgres.adaptQueryForScoringFunction(query, ScoringFunction.HAMMING)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("only supported for binary vectors")
        postgres.defaultScoringFunction(query) == ScoringFunction.HAMMING
    }

    void "a numeric scoring function is rejected for a binary vector query"() {
        when:
        postgres.adaptQueryForScoringFunction('e <~> ? <= ?', selected)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("not supported for binary vectors")

        where:
        selected << [ScoringFunction.COSINE, ScoringFunction.L2_EUCLIDEAN, ScoringFunction.DOT]
    }
}
