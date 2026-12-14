package io.micronaut.data.age.r2dbc.tck;

import io.micronaut.data.age.r2dbc.annotation.AgeR2dbcRepository;
import io.micronaut.data.graph.tck.repositories.ReactiveMovieSpecificationRepository;

@AgeR2dbcRepository
public interface AgeR2dbcMovieSpecificationRepository extends ReactiveMovieSpecificationRepository {
}
