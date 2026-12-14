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
package io.micronaut.data.jdbc.mapper;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.io.service.MicronautMetaServiceLoaderUtils;
import io.micronaut.core.io.service.ServiceDefinition;
import io.micronaut.core.io.service.SoftServiceLoader;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Finds the {@link GeneratedRowMapper} of an entity. The generated mappers are registered as Micronaut services
 * (a {@code META-INF/micronaut/} entry per mapper, written by the annotation processor next to the generated
 * class), so they are found without scanning and the registration is what a native image needs to load them.
 *
 * <p>The service entries are read once, on the first lookup, into a map by entity name: the mapper of an entity
 * is named after it, so nothing is loaded until the entity is looked up, and then only that entity's mapper. The
 * per-class cache is a {@link ClassValue}, so it holds no entity class reachable (an application redeployed under
 * a parent class loader holding data-jdbc is collected); it is static rather than per application context: a
 * mapper is stateless and belongs to its entity class, and a mapper whose entity class is not the one looked up
 * (another class loader) is treated as absent.</p>
 *
 * @since 5.3.0
 */
@Internal
public final class GeneratedRowMappers {

    private static final ClassValue<Optional<GeneratedRowMapper<?>>> MAPPERS = new ClassValue<>() {
        @Override
        protected Optional<GeneratedRowMapper<?>> computeValue(Class<?> type) {
            return load(type);
        }
    };

    /**
     * The names of the mapper services each class loader sees, read once per loader. The names hold no reference
     * to the loader, so a loader that goes away is collected with its entry.
     */
    private static final Map<ClassLoader, Set<String>> NAMES = Collections.synchronizedMap(new WeakHashMap<>());

    private GeneratedRowMappers() {
    }

    /**
     * @param entityType The entity type
     * @param <T>        The entity type
     * @return The mapper generated for the entity, or {@code null} when none was generated
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public static <T> GeneratedRowMapper<T> find(Class<T> entityType) {
        return (GeneratedRowMapper<T>) MAPPERS.get(entityType).orElse(null);
    }

    /**
     * The mapper is a service of the entity's class loader, where the entity's compilation wrote it; the loader of
     * this class may be a parent that does not see it.
     */
    private static Optional<GeneratedRowMapper<?>> load(Class<?> entityType) {
        ClassLoader classLoader = entityType.getClassLoader();
        if (classLoader == null) {
            classLoader = GeneratedRowMappers.class.getClassLoader();
        }
        String name = entityType.getName() + GeneratedRowMapper.CLASS_NAME_SUFFIX;
        if (!NAMES.computeIfAbsent(classLoader, GeneratedRowMappers::names).contains(name)) {
            return Optional.empty();
        }
        GeneratedRowMapper<?> mapper = instantiate(name, classLoader);
        return mapper != null && mapper.entityType() == entityType ? Optional.of(mapper) : Optional.empty();
    }

    /**
     * The names of the entries a class loader sees, read from the service directories without loading a class;
     * where there are no such resources (a native image, whose services are static) from the service definitions.
     */
    @SuppressWarnings("rawtypes")
    private static Set<String> names(ClassLoader classLoader) {
        Set<String> names;
        try {
            names = new HashSet<>(MicronautMetaServiceLoaderUtils.findMicronautMetaServiceEntries(classLoader, GeneratedRowMapper.class.getName()));
        } catch (IOException e) {
            names = new HashSet<>();
        }
        if (names.isEmpty()) {
            for (ServiceDefinition<GeneratedRowMapper> definition : SoftServiceLoader.load(GeneratedRowMapper.class, classLoader)) {
                names.add(definition.getName());
            }
        }
        return names;
    }

    /**
     * The one mapper wanted, as the service loader would instantiate it; where its constructor is not open to
     * reflection (a native image registers none) through the service definitions, which instantiate statically.
     */
    @Nullable
    @SuppressWarnings("rawtypes")
    private static GeneratedRowMapper<?> instantiate(String name, ClassLoader classLoader) {
        try {
            Class<?> mapperClass = Class.forName(name, true, classLoader);
            return (GeneratedRowMapper<?>) mapperClass.getDeclaredConstructor().newInstance();
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        } catch (ReflectiveOperationException e) {
            for (ServiceDefinition<GeneratedRowMapper> definition : SoftServiceLoader.load(GeneratedRowMapper.class, classLoader)) {
                if (definition.getName().equals(name) && definition.isPresent()) {
                    return definition.load();
                }
            }
            return null;
        }
    }
}
