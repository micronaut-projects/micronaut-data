package io.micronaut.data.oracle.graph.r2dbc.features;

import io.micronaut.data.graph.model.GraphRelationship;
import io.micronaut.data.oracle.graph.r2dbc.annotation.OracleGraphR2dbcRepository;
import io.micronaut.data.repository.jpa.reactive.ReactorJpaSpecificationExecutor;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.util.List;

@OracleGraphR2dbcRepository(graph = "r2dbc_features_graph")
public interface SensorNodeGraph extends ReactorCrudRepository<SensorNode, Long>, ReactorJpaSpecificationExecutor<SensorNode> {

    Flux<SensorNode> findByIdIn(List<Long> ids);

    Flux<SensorNode> findByIdNotIn(List<Long> ids);

    Flux<SensorNode> findByRecordedAtGreaterThan(OffsetDateTime cutoff);

    Flux<GraphRelationship<SensorNode, SensorNode>> findRelationshipsByLinks(Long from, Long to);

    Mono<SensorNode> insertReturning(SensorNode node);

    Mono<SensorNode> updateReturning(SensorNode node);
}
