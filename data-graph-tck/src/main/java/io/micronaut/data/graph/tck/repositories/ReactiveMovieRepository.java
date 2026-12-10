package io.micronaut.data.graph.tck.repositories;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.annotation.PathDirection;
import io.micronaut.data.graph.model.GraphRelationship;
import io.micronaut.data.graph.tck.entities.Movie;
import io.micronaut.data.graph.tck.entities.MovieSummary;
import io.micronaut.data.graph.tck.entities.Person;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.repository.reactive.ReactorPageableRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface ReactiveMovieRepository extends ReactorPageableRepository<Movie, String> {

    Flux<Movie> findByReleasedGreaterThanOrderByReleased(int year);

    Flux<Movie> findByTitleContainsIgnoreCase(String part);

    Mono<Long> countByReleasedLessThan(int year);

    Mono<Boolean> existsByTitle(String title);

    Flux<Movie> findByDirectorsName(String name);

    Flux<Movie> findByRolesPersonName(String name);

    Flux<String> findTitleByReleasedGreaterThanOrderByTitle(int released);

    Mono<Integer> findMaxReleased();

    Flux<MovieSummary> findByReleasedBetweenOrderByReleased(int from, int to);

    Mono<Void> updateReleased(@Id String title, Integer released);

    Mono<Long> deleteByReleasedLessThan(Integer released);

    Mono<Page<Movie>> findByReleasedGreaterThan(int released, Pageable pageable);

    CompletableFuture<Long> countByReleasedGreaterThan(int released);

    Mono<Boolean> existsRelationshipByDirectorsBetweenTitleAndName(String title, String name);

    Mono<Long> countRelationshipsByDirectors();

    Mono<Long> countRelationshipsByDirectors(@PathDirection Direction direction);

    Mono<Boolean> existsRelationshipByDirectorsBetweenReleasedAndId(int released, UUID director);

    Flux<GraphRelationship<Person, Movie>> findRelationshipsByDirectorsBetweenTitleAndName(String title, String name, @PathDirection Direction direction);
}
