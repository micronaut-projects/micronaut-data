package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.graph.annotation.RelationshipId;
import io.micronaut.data.graph.annotation.RelationshipProperties;
import io.micronaut.data.graph.annotation.TargetNode;

/**
 * A relationship entity whose properties take the names the column referencing its owner would have.
 */
@RelationshipProperties
@MappedEntity("calibrations")
public record Calibration(@RelationshipId Long id, Long gaugeId, Long ownerId, @TargetNode Target target) {
}
