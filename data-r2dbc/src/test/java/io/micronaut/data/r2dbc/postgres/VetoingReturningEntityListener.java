/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.r2dbc.postgres;

import io.micronaut.data.annotation.event.PostLoad;
import io.micronaut.data.annotation.event.PostRemove;
import io.micronaut.data.annotation.event.PreRemove;
import io.micronaut.data.annotation.event.PreUpdate;
import io.micronaut.data.event.EntityEventContext;
import io.micronaut.data.event.EntityEventListener;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.tck.entities.AssignedIdReturningEntity;
import io.micronaut.data.tck.entities.Student;
import jakarta.inject.Singleton;

import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Vetoes the update and the removal of the entities with the title or name {@link #VETOED}, and records the removals.
 */
@Singleton
public class VetoingReturningEntityListener implements EntityEventListener<Object> {

    public static final String VETOED = "Vetoed";

    private static final Set<Class<? extends Annotation>> EVENTS = Set.of(PreUpdate.class, PreRemove.class, PostRemove.class, PostLoad.class);

    private final List<String> removals = new CopyOnWriteArrayList<>();
    private final List<String> loads = new CopyOnWriteArrayList<>();

    @Override
    public boolean supports(RuntimePersistentEntity<Object> entity, Class<? extends Annotation> eventType) {
        Class<?> type = entity.getIntrospection().getBeanType();
        return EVENTS.contains(eventType) && (type == AssignedIdReturningEntity.class || type == Student.class);
    }

    @Override
    public boolean preUpdate(EntityEventContext<Object> context) {
        return !VETOED.equals(getTitle(context));
    }

    @Override
    public boolean preRemove(EntityEventContext<Object> context) {
        removals.add("pre " + getTitle(context));
        return !VETOED.equals(getTitle(context));
    }

    @Override
    public void postRemove(EntityEventContext<Object> context) {
        removals.add("post " + getTitle(context));
    }

    @Override
    public void postLoad(EntityEventContext<Object> context) {
        loads.add(getTitle(context));
    }

    /**
     * @return The loaded entities, in order
     */
    public List<String> getLoads() {
        return loads;
    }

    /**
     * @return The calls for removals, in order
     */
    public List<String> getRemovals() {
        return removals;
    }

    private static String getTitle(EntityEventContext<Object> context) {
        Object entity = context.getEntity();
        return entity instanceof Student student ? student.getName() : ((AssignedIdReturningEntity) entity).getTitle();
    }
}
