package io.micronaut.data.neo4j.features;

import io.micronaut.data.neo4j.annotation.Neo4jRepository;
import io.micronaut.data.repository.async.AsyncCrudRepository;

@Neo4jRepository
public interface AsyncTagRepository extends AsyncCrudRepository<Tag, Long> {
}
