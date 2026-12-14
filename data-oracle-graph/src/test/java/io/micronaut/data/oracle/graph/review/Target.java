package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.annotation.Relationship;

import java.util.List;

/**
 * A node whose relationship has the name of the node, so the columns of the edge table would share a name.
 */
@Node("targets")
public record Target(@Id Long id, String name, @Relationship("AIMS_AT") List<Gauge> target) {
}
