package io.micronaut.data.graph.tck.repositories;

import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.annotation.PathDirection;
import io.micronaut.data.graph.annotation.PathLimit;
import io.micronaut.data.graph.model.GraphRelationship;
import io.micronaut.data.graph.tck.entities.Person;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

public interface ReactivePersonRepository extends ReactorCrudRepository<Person, UUID> {

    Mono<Person> findByName(String name);

    Flux<Person> findByAcquaintancesName(String name);

    Flux<Person> findByEndorsersName(String name);

    Flux<Person> findByMentorName(String name);

    @PathLimit(5)
    Mono<Boolean> existsPathByMentorBetweenName(String from, String to);

    @PathLimit(5)
    @PathDirection(Direction.INCOMING)
    Mono<Boolean> hasPathByMentorBetweenName(String from, String to);

    @PathLimit(5)
    Mono<Long> countPathsByMentorBetweenName(String from, String to, @PathDirection Direction direction);

    @PathLimit(5)
    Mono<Boolean> existsPathByMentorBetweenNameAndId(String from, UUID to);

    Flux<GraphRelationship<Person, Person>> findRelationshipsByMentorBetweenName(String from, String to, @PathDirection Direction direction);
}
