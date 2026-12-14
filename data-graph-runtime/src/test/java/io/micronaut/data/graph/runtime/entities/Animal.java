package io.micronaut.data.graph.runtime.entities;

import io.micronaut.data.graph.annotation.Node;
import io.micronaut.serde.annotation.Serdeable;

@Serdeable
@Node(labels = {"Animal", "Creature"})
public class Animal extends Creature {
}
