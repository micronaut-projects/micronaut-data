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
package io.micronaut.data.runtime.operations.internal.sql;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport;
import io.micronaut.data.model.vector.search.ScoringFunction;
import org.jspecify.annotations.Nullable;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Runtime Micronaut bean implementations of dialect-specific vector scoring-function strategies.
 *
 * @since 5.0.0
 */
@Internal
final class VectorScoringDialectSupports {

    private VectorScoringDialectSupports() {
    }

    /**
     * PostgreSQL vector scoring-function strategy.
     */
    @Singleton
    @Named("POSTGRES")
    static final class Postgres implements VectorScoringDialectSupport {

        private static final Set<ScoringFunction> POSTGRES_SCORING_FUNCTIONS = Collections.unmodifiableSet(EnumSet.of(
            ScoringFunction.COSINE,
            ScoringFunction.L2_EUCLIDEAN,
            ScoringFunction.DOT,
            ScoringFunction.HAMMING,
            ScoringFunction.JACCARD
        ));

        @Override
        public Dialect dialect() {
            return Dialect.POSTGRES;
        }

        @Override
        public Set<ScoringFunction> supportedScoringFunctions() {
            return POSTGRES_SCORING_FUNCTIONS;
        }

        @Override
        public @Nullable ScoringFunction defaultScoringFunction() {
            return VectorScoringDialectSupport.defaultScoringFunctionForDialect(dialect());
        }

        @Override
        public String adaptQueryForScoringFunction(String query, ScoringFunction selected) {
            // pgvector defines Hamming and Jaccard distance for bit operands only, and the others for numeric operands only
            boolean binaryFunction = selected == ScoringFunction.HAMMING || selected == ScoringFunction.JACCARD;
            if (binaryFunction && query.contains("<=>")) {
                throw new IllegalArgumentException("Scoring function " + selected + " is only supported for binary vectors on PostgreSQL");
            }
            if (!binaryFunction && query.contains("<~>")) {
                throw new IllegalArgumentException("Scoring function " + selected + " is not supported for binary vectors on PostgreSQL. Use HAMMING or JACCARD.");
            }
            String operator = switch (selected) {
                case COSINE -> "<=>";
                case L2_EUCLIDEAN -> "<->";
                case DOT -> "<#>";
                case HAMMING -> "<~>";
                case JACCARD -> "<%>";
                default -> throw new IllegalArgumentException("Scoring function " + selected + " is not supported for PostgreSQL");
            };
            // derived queries default to cosine distance, or to Hamming distance for bit vectors
            return query.replace("<=>", operator).replace("<~>", operator);
        }
    }

    /**
     * Oracle vector scoring-function strategy.
     */
    @Singleton
    @Named("ORACLE")
    static final class Oracle implements VectorScoringDialectSupport {

        private static final Set<ScoringFunction> ORACLE_SCORING_FUNCTIONS = Collections.unmodifiableSet(EnumSet.of(
            ScoringFunction.COSINE,
            ScoringFunction.L2_EUCLIDEAN,
            ScoringFunction.L2_EUCLIDEAN_SQUARED,
            ScoringFunction.DOT,
            ScoringFunction.L1_MANHATTAN,
            ScoringFunction.HAMMING,
            ScoringFunction.JACCARD
        ));

        @Override
        public Dialect dialect() {
            return Dialect.ORACLE;
        }

        @Override
        public Set<ScoringFunction> supportedScoringFunctions() {
            return ORACLE_SCORING_FUNCTIONS;
        }

        @Override
        public @Nullable ScoringFunction defaultScoringFunction() {
            return VectorScoringDialectSupport.defaultScoringFunctionForDialect(dialect());
        }

        @Override
        public String adaptQueryForScoringFunction(String query, ScoringFunction selected) {
            String metric = switch (selected) {
                case COSINE -> "COSINE";
                case L2_EUCLIDEAN -> "EUCLIDEAN";
                case L2_EUCLIDEAN_SQUARED -> "EUCLIDEAN_SQUARED";
                case DOT -> "DOT";
                case L1_MANHATTAN -> "MANHATTAN";
                case HAMMING -> "HAMMING";
                case JACCARD -> "JACCARD";
                default -> throw new IllegalArgumentException("Scoring function " + selected + " is not supported for Oracle");
            };
            // derived queries default to COSINE, or to HAMMING for binary vectors
            return query.replace(",COSINE)", "," + metric + ")")
                .replace(",HAMMING)", "," + metric + ")");
        }
    }

    /**
     * MySQL vector scoring-function strategy.
     */
    @Singleton
    @Named("MYSQL")
    static final class MySql implements VectorScoringDialectSupport {

        private static final Set<ScoringFunction> MYSQL_SCORING_FUNCTIONS = Collections.unmodifiableSet(EnumSet.of(
            ScoringFunction.COSINE,
            ScoringFunction.L2_EUCLIDEAN,
            ScoringFunction.DOT
        ));

        @Override
        public Dialect dialect() {
            return Dialect.MYSQL;
        }

        @Override
        public Set<ScoringFunction> supportedScoringFunctions() {
            return MYSQL_SCORING_FUNCTIONS;
        }

        @Override
        public @Nullable ScoringFunction defaultScoringFunction() {
            return VectorScoringDialectSupport.defaultScoringFunctionForDialect(dialect());
        }

        @Override
        public String adaptQueryForScoringFunction(String query, ScoringFunction selected) {
            String metric = switch (selected) {
                case COSINE -> "COSINE";
                case L2_EUCLIDEAN -> "EUCLIDEAN";
                case DOT -> "DOT";
                default -> throw new IllegalArgumentException("Scoring function " + selected + " is not supported for MySQL");
            };
            return query.replace(",'EUCLIDEAN')", ",'" + metric + "')");
        }
    }
}
