package io.micronaut.data.oracle.graph.r2dbc.features;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.annotation.DynamicAttributes;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.annotation.Relationship;
import io.micronaut.data.graph.model.DynamicAttributeHolder;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Node(value = "sensors", labels = "Sensor")
public class SensorNode implements DynamicAttributeHolder {

    @Id
    private final Long id;

    private final String name;

    @Nullable
    private final OffsetDateTime recordedAt;

    @DynamicAttributes
    private Map<String, Object> attributes = new LinkedHashMap<>();

    @Relationship(value = "LINKS", direction = Direction.UNDIRECTED)
    private List<SensorNode> links = new ArrayList<>();

    public SensorNode(Long id, String name, @Nullable OffsetDateTime recordedAt) {
        this.id = id;
        this.name = name;
        this.recordedAt = recordedAt;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    @Nullable
    public OffsetDateTime getRecordedAt() {
        return recordedAt;
    }

    public Map<String, Object> getAttributes() {
        return attributes;
    }

    public void setAttributes(Map<String, Object> attributes) {
        this.attributes = attributes;
    }

    public List<SensorNode> getLinks() {
        return links;
    }

    public void setLinks(List<SensorNode> links) {
        this.links = links;
    }

    @Override
    public Map<String, Object> dynamicAttributes() {
        return attributes;
    }
}
