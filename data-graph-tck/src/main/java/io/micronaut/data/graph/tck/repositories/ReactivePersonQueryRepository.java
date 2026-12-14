package io.micronaut.data.graph.tck.repositories;

import io.micronaut.data.graph.annotation.PathLimit;
import io.micronaut.data.graph.model.GraphPath;
import io.micronaut.data.graph.tck.entities.Person;
import reactor.core.publisher.Mono;

/**
 * Shortest-path reactive queries, for graph databases that support them.
 */
public interface ReactivePersonQueryRepository extends ReactivePersonRepository {

    @PathLimit(5)
    Mono<GraphPath<Person>> findShortestPathByMentorBetweenName(String from, String to);
}
