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
package io.micronaut.data.graph.runtime.operations;

import io.micronaut.context.ApplicationContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.data.annotation.TenantId;
import io.micronaut.data.event.EntityEventListener;
import io.micronaut.data.exceptions.MappingException;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import org.jspecify.annotations.Nullable;

/**
 * The entity registry of the graph operations, which rejects entities the graph processor would have rejected at
 * compile time. An entity compiled without the graph processor, such as one of a module that does not run it, is
 * otherwise used as it is.
 *
 * <p>A {@link TenantId} property is rejected: saves, updates and deletes match a node by its identifier alone, and
 * queries do not filter by the tenant, so the operations would not be restricted to the tenant.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class GraphEntityRegistry implements RuntimeEntityRegistry {

    /**
     * The name of the {@link TenantId} property of a type, or an empty string.
     */
    private static final ClassValue<String> TENANT_ID = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> type) {
            return BeanIntrospector.SHARED.findIntrospection(type)
                .flatMap(introspection -> introspection.getBeanProperties().stream()
                    .filter(property -> property.getAnnotationMetadata().hasStereotype(TenantId.class))
                    .findFirst())
                .map(BeanProperty::getName)
                .orElse("");
        }
    };

    private final RuntimeEntityRegistry delegate;

    private GraphEntityRegistry(RuntimeEntityRegistry delegate) {
        this.delegate = delegate;
    }

    /**
     * @param registry The registry
     * @return The registry that checks the entities of the graph operations
     */
    static RuntimeEntityRegistry of(RuntimeEntityRegistry registry) {
        return registry instanceof GraphEntityRegistry ? registry : new GraphEntityRegistry(registry);
    }

    @Override
    public EntityEventListener<Object> getEntityEventListener() {
        return delegate.getEntityEventListener();
    }

    @Override
    public Object autoPopulateRuntimeProperty(RuntimePersistentProperty<?> persistentProperty, @Nullable Object previousValue) {
        return delegate.autoPopulateRuntimeProperty(persistentProperty, previousValue);
    }

    @Override
    public <T> RuntimePersistentEntity<T> getEntity(Class<T> type) {
        return check(delegate.getEntity(type));
    }

    @Override
    public <T> RuntimePersistentEntity<T> newEntity(Class<T> type) {
        return check(delegate.newEntity(type));
    }

    @Override
    public ApplicationContext getApplicationContext() {
        return delegate.getApplicationContext();
    }

    private static <T> RuntimePersistentEntity<T> check(RuntimePersistentEntity<T> entity) {
        String property = TENANT_ID.get(entity.getIntrospection().getBeanType());
        if (!property.isEmpty()) {
            throw new MappingException("@TenantId is not supported on graph entities, as saves, updates and deletes are not restricted to the tenant: "
                + "use the multi-tenancy mode SCHEMA or DATASOURCE to keep a graph per tenant: " + entity.getName() + "." + property);
        }
        return entity;
    }
}
