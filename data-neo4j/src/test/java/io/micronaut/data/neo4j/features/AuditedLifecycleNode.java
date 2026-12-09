package io.micronaut.data.neo4j.features;

import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.DateUpdated;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.event.PostLoad;
import io.micronaut.data.annotation.event.PostPersist;
import io.micronaut.data.annotation.event.PostRemove;
import io.micronaut.data.annotation.event.PostUpdate;
import io.micronaut.data.annotation.event.PrePersist;
import io.micronaut.data.annotation.event.PreRemove;
import io.micronaut.data.annotation.event.PreUpdate;
import io.micronaut.data.graph.annotation.Node;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Node
public class AuditedLifecycleNode {

    public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    @Id
    private final String id;

    private String label;

    @DateCreated
    @Nullable
    private Instant createdAt;

    @DateUpdated
    @Nullable
    private Instant updatedAt;

    public AuditedLifecycleNode(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String getId() {
        return id;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    @Nullable
    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(@Nullable Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Nullable
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(@Nullable Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    @PrePersist
    void onPrePersist() {
        EVENTS.add("prePersist:" + id);
    }

    @PostPersist
    void onPostPersist() {
        EVENTS.add("postPersist:" + id);
    }

    @PreUpdate
    void onPreUpdate() {
        EVENTS.add("preUpdate:" + id);
    }

    @PostUpdate
    void onPostUpdate() {
        EVENTS.add("postUpdate:" + id);
    }

    @PreRemove
    void onPreRemove() {
        EVENTS.add("preRemove:" + id);
    }

    @PostRemove
    void onPostRemove() {
        EVENTS.add("postRemove:" + id);
    }

    @PostLoad
    void onPostLoad() {
        EVENTS.add("postLoad:" + id);
    }
}
