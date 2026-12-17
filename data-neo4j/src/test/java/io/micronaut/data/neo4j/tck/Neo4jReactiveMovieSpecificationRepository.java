package io.micronaut.data.neo4j.tck;

import io.micronaut.data.graph.tck.repositories.ReactiveMovieSpecificationRepository;
import io.micronaut.data.neo4j.annotation.Neo4jRepository;

@Neo4jRepository
public interface Neo4jReactiveMovieSpecificationRepository extends ReactiveMovieSpecificationRepository {
}
