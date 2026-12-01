/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.search.document.init;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.runtime.search.SearchCapabilities;
import io.micronaut.data.runtime.search.SearchIndexOperations;
import io.micronaut.data.search.document.runtime.DocumentSearchRepositoryOperations;
import io.micronaut.data.search.document.runtime.SearchTransport;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@link SearchIndexOperations} of the document search stores: the index of an entity holds its documents,
 * so {@link #drop} removes them too, and {@link #sync} refreshes the index. Each operation acts on the store
 * of the repositories of the entity, see {@link SearchIndexTargets}.
 *
 * @since 5.3.0
 */
@Experimental
@Singleton
@Requires(beans = DocumentSearchRepositoryOperations.class)
public final class DocumentSearchIndexOperations implements SearchIndexOperations, SearchCapabilities {

    // Elasticsearch and OpenSearch serve every portable feature natively, vectors through dense_vector and knn_vector
    private static final Set<SearchCapability> CAPABILITIES = EnumSet.of(SearchCapability.PHRASE, SearchCapability.PREFIX, SearchCapability.FUZZY,
        SearchCapability.FUZZINESS, SearchCapability.FIELD_SCOPE, SearchCapability.BOOST, SearchCapability.HIGHLIGHT, SearchCapability.LANGUAGE_OVERRIDE,
        SearchCapability.MIN_SCORE, SearchCapability.VECTOR, SearchCapability.HYBRID);

    private final List<DocumentSearchRepositoryOperations> operations;
    private final RuntimeEntityRegistry runtimeEntityRegistry;
    private final BeanContext beanContext;
    // resolved on first use, once the repositories and their operations are defined
    private volatile @Nullable Map<Class<?>, List<DocumentSearchRepositoryOperations>> targets;

    DocumentSearchIndexOperations(List<DocumentSearchRepositoryOperations> operations, RuntimeEntityRegistry runtimeEntityRegistry, BeanContext beanContext) {
        this.operations = operations;
        this.runtimeEntityRegistry = runtimeEntityRegistry;
        this.beanContext = beanContext;
    }

    @Override
    public Set<SearchCapability> getSearchCapabilities(Class<?> entityType) {
        return runtimeEntityRegistry.getEntity(entityType).getAnnotationMetadata().hasAnnotation(Searchable.class) ? CAPABILITIES : Set.of();
    }

    @Override
    public boolean exists(Class<?> entityType) {
        List<DocumentSearchRepositoryOperations> targetOperations = operationsFor(entityType);
        for (DocumentSearchRepositoryOperations ops : targetOperations) {
            if (!ops.getTransport().indexExists(ops.getIndexName(entityType))) {
                return false;
            }
        }
        return !targetOperations.isEmpty();
    }

    @Override
    public void create(Class<?> entityType) {
        RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(entityType);
        for (DocumentSearchRepositoryOperations ops : operationsFor(entityType)) {
            String index = ops.getIndexName(entityType);
            SearchTransport transport = ops.getTransport();
            if (!transport.indexExists(index)) {
                SearchIndexTargets.createIndex(transport, index, SearchIndexDefinitions.mappingFor(entity, transport));
            }
        }
    }

    @Override
    public void drop(Class<?> entityType) {
        for (DocumentSearchRepositoryOperations ops : operationsFor(entityType)) {
            String index = ops.getIndexName(entityType);
            if (ops.getTransport().indexExists(index)) {
                ops.getTransport().deleteIndex(index);
            }
        }
    }

    @Override
    public void sync(Class<?> entityType) {
        for (DocumentSearchRepositoryOperations ops : operationsFor(entityType)) {
            ops.getTransport().refresh(ops.getIndexName(entityType));
        }
    }

    /**
     * The operations whose store holds the index of an entity: those of its repositories, or every one for an
     * entity no document search repository stores.
     */
    private List<DocumentSearchRepositoryOperations> operationsFor(Class<?> entityType) {
        Map<Class<?>, List<DocumentSearchRepositoryOperations>> resolved = targets;
        if (resolved == null) {
            resolved = SearchIndexTargets.resolve(beanContext, operations);
            targets = resolved;
        }
        return resolved.getOrDefault(entityType, operations);
    }
}
