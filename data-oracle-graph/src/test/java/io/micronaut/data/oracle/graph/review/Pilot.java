package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.annotation.Relationship;

import java.util.List;

/**
 * One side of an undirected relationship declared on both of its nodes.
 */
@Node("pilots")
public record Pilot(@Id Long id, String name,
                    @Relationship(type = "FLIES_WITH", direction = Direction.UNDIRECTED) List<Navigator> navigators) {
}
