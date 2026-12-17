package io.micronaut.data.graph.tck.repositories;

import io.micronaut.data.graph.tck.entities.Movie;
import io.micronaut.data.model.Limit;
import io.micronaut.data.repository.GenericRepository;
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification;
import io.micronaut.data.repository.jpa.reactive.ReactorJpaSpecificationExecutor;
import reactor.core.publisher.Flux;

public interface ReactiveMovieSpecificationRepository extends GenericRepository<Movie, String>, ReactorJpaSpecificationExecutor<Movie> {

    Flux<Movie> findAll(PredicateSpecification<Movie> spec, Limit limit);
}
