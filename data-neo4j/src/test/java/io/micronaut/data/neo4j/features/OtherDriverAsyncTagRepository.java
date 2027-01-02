package io.micronaut.data.neo4j.features;

import io.micronaut.data.neo4j.annotation.Neo4jRepository;
import io.micronaut.data.repository.async.AsyncCrudRepository;

@Neo4jRepository("other")
public interface OtherDriverAsyncTagRepository extends AsyncCrudRepository<Tag, Long> {
}
