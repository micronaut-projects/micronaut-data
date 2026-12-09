package io.micronaut.data.oracle.graph.r2dbc.tck;

import io.micronaut.data.graph.tck.repositories.ReactiveMovieSpecificationRepository;
import io.micronaut.data.oracle.graph.r2dbc.annotation.OracleGraphR2dbcRepository;

@OracleGraphR2dbcRepository(graph = "tck")
public interface OracleR2dbcMovieSpecificationRepository extends ReactiveMovieSpecificationRepository {
}
