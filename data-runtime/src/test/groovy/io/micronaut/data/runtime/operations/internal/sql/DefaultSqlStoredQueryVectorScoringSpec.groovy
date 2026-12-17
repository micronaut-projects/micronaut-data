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
package io.micronaut.data.runtime.operations.internal.sql

import io.micronaut.core.convert.ConversionService
import io.micronaut.data.model.entities.Book
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.vector.search.ScoringFunction
import io.micronaut.data.runtime.operations.internal.query.DefaultBindableParametersStoredQuerySpec
import spock.lang.Specification

class DefaultSqlStoredQueryVectorScoringSpec extends Specification {

    DefaultSqlStoredQuery<Book, Object> storedQuery = new DefaultSqlStoredQuery<>(
        new DefaultBindableParametersStoredQuerySpec.SimpleStoredQuery([]), new RuntimePersistentEntity<>(Book), new SqlQueryBuilder(), ConversionService.SHARED)

    void "the default scoring function is resolved from the query once"() {
        given:
            def support = Mock(VectorScoringDialectSupport)

        when:
            def first = storedQuery.getDefaultVectorScoringFunction(support)
            def second = storedQuery.getDefaultVectorScoringFunction(support)

        then:
            1 * support.defaultScoringFunction("Q") >> ScoringFunction.HAMMING
            first == ScoringFunction.HAMMING
            second == ScoringFunction.HAMMING
    }

    void "the prepared queries of a stored query share its default scoring function"() {
        given:
            def support = Mock(VectorScoringDialectSupport) {
                dialect() >> storedQuery.dialect
            }
            def resolver = new VectorScoringSupportResolver([support])

        when:
            def first = new DefaultSqlPreparedQuery<Book, Object>(storedQuery, resolver)
            def second = new DefaultSqlPreparedQuery<Book, Object>(storedQuery, resolver)

        then: "the query is scanned for its vector operators once"
            1 * support.defaultScoringFunction("Q") >> ScoringFunction.HAMMING
            first.vectorScoringFunction == ScoringFunction.HAMMING
            second.vectorScoringFunction == ScoringFunction.HAMMING
    }

    void "a missing default scoring function is cached too"() {
        given:
            def support = Mock(VectorScoringDialectSupport)

        when:
            def first = storedQuery.getDefaultVectorScoringFunction(support)
            def second = storedQuery.getDefaultVectorScoringFunction(support)

        then:
            1 * support.defaultScoringFunction("Q") >> null
            first == null
            second == null
    }

    void "another support resolves the default scoring function again"() {
        given:
            def support = Mock(VectorScoringDialectSupport)
            def other = Mock(VectorScoringDialectSupport)

        when:
            storedQuery.getDefaultVectorScoringFunction(support)
            def resolved = storedQuery.getDefaultVectorScoringFunction(other)

        then:
            1 * support.defaultScoringFunction("Q") >> ScoringFunction.HAMMING
            1 * other.defaultScoringFunction("Q") >> ScoringFunction.COSINE
            resolved == ScoringFunction.COSINE
    }
}
