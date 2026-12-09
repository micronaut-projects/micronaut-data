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
import io.micronaut.context.exceptions.NonUniqueBeanException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.annotation.RepositoryConfiguration;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.search.document.runtime.DocumentSearchRepositoryOperations;
import io.micronaut.data.search.document.runtime.SearchTransport;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The operations whose store holds the index of each entity: the operations the document search repositories of
 * the entity select by their store type and name, so an index is created on the cluster its repositories use and
 * not on every cluster. A {@link Searchable} entity that no repository stores, which the operations bean or a
 * {@code SearchQueryExecutor} may index, has no known store and is indexed by every operations bean.
 *
 * @since 5.3.0
 */
@Internal
final class SearchIndexTargets {

    private SearchIndexTargets() {
    }

    /**
     * @param beanContext The bean context, to find the repositories and their operations
     * @param all Every document search operations bean
     * @return The operations of each indexed entity type, in a stable order
     */
    static Map<Class<?>, List<DocumentSearchRepositoryOperations>> resolve(BeanContext beanContext, List<DocumentSearchRepositoryOperations> all) {
        Map<Class<?>, List<DocumentSearchRepositoryOperations>> targets = new LinkedHashMap<>();
        // a @Searchable entity of a SQL or MongoDB repository has no index here
        Set<Class<?>> otherStores = new HashSet<>();
        Set<Class<?>> documentStores = new HashSet<>();
        for (BeanDefinition<?> definition : beanContext.getBeanDefinitions(Qualifiers.byStereotype(Repository.class))) {
            addRepository(beanContext, definition, targets, otherStores, documentStores);
        }
        for (BeanIntrospection<Object> introspection : BeanIntrospector.SHARED.findIntrospections(MappedEntity.class)) {
            Class<Object> type = introspection.getBeanType();
            if (introspection.hasAnnotation(Searchable.class) && !otherStores.contains(type) && !documentStores.contains(type)
                && isConcreteTopLevel(type)) {
                targets.put(type, all);
            }
        }
        return targets;
    }

    private static boolean isConcreteTopLevel(Class<?> type) {
        return !type.getName().contains("$") && !Modifier.isAbstract(type.getModifiers());
    }

    /**
     * Adds the root entities of a repository: to the targets of its operations when it is a document search
     * repository, to the entities of the other stores otherwise.
     */
    private static void addRepository(BeanContext beanContext, BeanDefinition<?> definition,
                                      Map<Class<?>, List<DocumentSearchRepositoryOperations>> targets,
                                      Set<Class<?>> otherStores, Set<Class<?>> documentStores) {
        Class<?> operationsType = definition.classValue(RepositoryConfiguration.class, "operations").orElse(null);
        boolean documentStore = operationsType != null && DocumentSearchRepositoryOperations.class.isAssignableFrom(operationsType);
        DocumentSearchRepositoryOperations operations = operationsType != null && documentStore
            ? operationsOf(beanContext, operationsType.asSubclass(DocumentSearchRepositoryOperations.class), definition)
            : null;
        for (ExecutableMethod<?, ?> method : definition.getExecutableMethods()) {
            Class<?> rootEntity = method.classValue(DataMethod.class, DataMethod.META_MEMBER_ROOT_ENTITY).orElse(null);
            if (rootEntity == null) {
                continue;
            }
            if (!documentStore) {
                otherStores.add(rootEntity);
            } else {
                documentStores.add(rootEntity);
                if (operations != null) {
                    addTarget(targets, rootEntity, operations);
                }
            }
        }
    }

    private static void addTarget(Map<Class<?>, List<DocumentSearchRepositoryOperations>> targets, Class<?> type, DocumentSearchRepositoryOperations operations) {
        List<DocumentSearchRepositoryOperations> list = targets.computeIfAbsent(type, ignored -> new ArrayList<>());
        if (!list.contains(operations)) {
            list.add(operations);
        }
    }

    /**
     * The operations a repository uses: the bean of its operations type named after its annotation value, or the only
     * or primary one for a repository without a name, as the repository interceptor resolves it; {@code null} when
     * there is none, or several without a primary one, so the repository fails on first use.
     */
    @Nullable
    private static DocumentSearchRepositoryOperations operationsOf(BeanContext beanContext,
                                                                   Class<? extends DocumentSearchRepositoryOperations> operationsType,
                                                                   BeanDefinition<?> definition) {
        // a repository without a name takes the only, or the primary, operations bean, as the repository interceptor does
        String name = definition.stringValue(Repository.class).filter(value -> !value.isEmpty()).orElse(null);
        try {
            return name == null
                ? beanContext.findBean(operationsType).orElse(null)
                : beanContext.findBean(operationsType, Qualifiers.byName(name)).orElse(null);
        } catch (NonUniqueBeanException e) {
            return null;
        }
    }

    /**
     * Creates an index that did not exist, leaving alone one that a concurrent create, by another instance of the
     * application or the startup index creator, made in the meantime: the store then rejects the create as an
     * index that exists.
     *
     * @param transport The transport
     * @param index The index name
     * @param mapping The index body
     */
    static void createIndex(SearchTransport transport, String index, String mapping) {
        try {
            transport.createIndex(index, mapping);
        } catch (DataAccessException e) {
            if (!transport.indexExists(index)) {
                throw e;
            }
        }
    }
}
