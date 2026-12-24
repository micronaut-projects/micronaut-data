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

import io.micronaut.data.annotation.event.PreRemove;
import io.micronaut.data.annotation.event.PreUpdate;
import io.micronaut.data.event.EntityEventContext;
import io.micronaut.data.event.EntityEventListener;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.tck.entities.AssignedIdReturningEntity;
import jakarta.inject.Singleton;

import java.lang.annotation.Annotation;

/**
 * Vetoes the update and the removal of the entities with the title {@link #VETOED}.
 */
@Singleton
public class VetoingReturningEntityListener implements EntityEventListener<AssignedIdReturningEntity> {

    public static final String VETOED = "Vetoed";

    @Override
    public boolean supports(RuntimePersistentEntity<AssignedIdReturningEntity> entity, Class<? extends Annotation> eventType) {
        return entity.getIntrospection().getBeanType() == AssignedIdReturningEntity.class
            && (eventType == PreUpdate.class || eventType == PreRemove.class);
    }

    @Override
    public boolean preUpdate(EntityEventContext<AssignedIdReturningEntity> context) {
        return !VETOED.equals(context.getEntity().getTitle());
    }

    @Override
    public boolean preRemove(EntityEventContext<AssignedIdReturningEntity> context) {
        return !VETOED.equals(context.getEntity().getTitle());
    }
}
