package io.micronaut.data.graph.runtime.entities;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.DynamicRelationships;
import io.micronaut.data.graph.annotation.Labels;
import io.micronaut.data.graph.annotation.Node;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * An abstract node entity, which no node is read as.
 */
@Node(labels = {"Creature"})
public abstract class Creature {
    @Id
    private String name;
    @Labels
    private Set<String> labels = new LinkedHashSet<>();
    @DynamicRelationships
    private Map<String, Set<Object>> related = new LinkedHashMap<>();

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Set<String> getLabels() {
        return labels;
    }

    public void setLabels(Set<String> labels) {
        this.labels = labels;
    }

    public Map<String, Set<Object>> getRelated() {
        return related;
    }

    public void setRelated(Map<String, Set<Object>> related) {
        this.related = related;
    }
}
