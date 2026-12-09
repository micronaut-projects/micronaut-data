package io.micronaut.data.neo4j.tck;

import io.micronaut.data.graph.tck.repositories.ReactiveArticleRepository;
import io.micronaut.data.neo4j.annotation.Neo4jRepository;

@Neo4jRepository
public interface Neo4jReactiveArticleRepository extends ReactiveArticleRepository {
}
