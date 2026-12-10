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
package io.micronaut.data.mongodb.init;

import com.mongodb.MongoCommandException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.mongodb.conf.RequiresSyncMongo;
import io.micronaut.data.mongodb.operations.MongoCollectionNameProvider;
import io.micronaut.data.mongodb.operations.MongoDatabaseNameProvider;
import io.micronaut.data.runtime.search.SearchIndexOperations;
import io.micronaut.inject.qualifiers.Qualifiers;
import jakarta.inject.Inject;
import org.bson.Document;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@link SearchIndexOperations} of MongoDB: the {@code $text} index of a {@code @Searchable} entity, or
 * the search and vector search indexes of a {@code @MongoSearchIndex} one. {@link #sync} waits until the
 * search indexes are queryable, as MongoDB Search builds them asynchronously. There is one bean per
 * {@link MongoClient}, like the repository operations, each working on the databases of its server.
 *
 * @since 5.3.0
 */
@Experimental
@EachBean(MongoClient.class)
@RequiresSyncMongo
public final class MongoSearchIndexOperations implements SearchIndexOperations {

    private static final Duration SYNC_TIMEOUT = Duration.ofMinutes(2);
    private static final String STATUS = "status";
    private static final String NAME = "name";
    // NamespaceExists: the collection was created between the check and the creation
    private static final int NAMESPACE_EXISTS = 48;

    private final MongoClient mongoClient;
    private final MongoDatabaseNameProvider databaseNameProvider;
    private final MongoCollectionNameProvider collectionNameProvider;
    private final RuntimeEntityRegistry runtimeEntityRegistry;

    @Inject
    MongoSearchIndexOperations(@Nullable @Parameter String serverName,
                               BeanContext beanContext,
                               MongoClient mongoClient,
                               MongoCollectionNameProvider collectionNameProvider,
                               RuntimeEntityRegistry runtimeEntityRegistry) {
        this(mongoClient,
            // the provider of the same server, as DefaultMongoRepositoryOperations resolves it
            beanContext.getBean(MongoDatabaseNameProvider.class, "Primary".equals(serverName) || serverName == null ? null : Qualifiers.byName(serverName)),
            collectionNameProvider,
            runtimeEntityRegistry);
    }

    MongoSearchIndexOperations(MongoClient mongoClient,
                               MongoDatabaseNameProvider databaseNameProvider,
                               MongoCollectionNameProvider collectionNameProvider,
                               RuntimeEntityRegistry runtimeEntityRegistry) {
        this.mongoClient = mongoClient;
        this.databaseNameProvider = databaseNameProvider;
        this.collectionNameProvider = collectionNameProvider;
        this.runtimeEntityRegistry = runtimeEntityRegistry;
    }

    @Override
    public boolean exists(Class<?> entityType) {
        RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(entityType);
        MongoCollection<Document> collection = collection(entity);
        List<String> searchIndexes = searchIndexNames(entity);
        if (!searchIndexes.isEmpty()) {
            return existingSearchIndexNames(collection).containsAll(searchIndexes);
        }
        AbstractMongoCollectionsCreator.TextIndexDefinition textIndex = AbstractMongoCollectionsCreator.textIndexDefinition(entity, collection.getNamespace().getCollectionName());
        // a collection holds at most one text index, which the startup creator keeps whatever its name
        return textIndex != null && existingTextIndex(collection) != null;
    }

    @Override
    public void create(Class<?> entityType) {
        RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(entityType);
        AbstractMongoCollectionsCreator.SearchIndexDefinition searchIndex = AbstractMongoCollectionsCreator.searchIndexDefinition(entity);
        AbstractMongoCollectionsCreator.VectorIndexDefinition vectorIndex = AbstractMongoCollectionsCreator.vectorIndexDefinition(entity);
        if (searchIndex != null || vectorIndex != null) {
            // MongoDB Search refuses an index on a collection that does not exist yet
            MongoCollection<Document> collection = ensureCollection(entity);
            Set<String> names = existingSearchIndexNames(collection);
            if (searchIndex != null && !names.contains(searchIndex.name())) {
                createIgnoringConcurrent(() -> collection.createSearchIndex(searchIndex.name(), searchIndex.definition()));
            }
            if (vectorIndex != null && !names.contains(vectorIndex.name())) {
                createIgnoringConcurrent(() -> collection.createSearchIndexes(List.of(vectorIndex.model())));
            }
            return;
        }
        MongoCollection<Document> collection = collection(entity);
        AbstractMongoCollectionsCreator.TextIndexDefinition textIndex = AbstractMongoCollectionsCreator.textIndexDefinition(entity, collection.getNamespace().getCollectionName());
        if (textIndex != null && existingTextIndex(collection) == null) {
            collection.createIndex(textIndex.keys(), textIndex.options());
        }
    }

    @Override
    public void drop(Class<?> entityType) {
        RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(entityType);
        MongoCollection<Document> collection = collection(entity);
        List<String> searchIndexes = searchIndexNames(entity);
        if (!searchIndexes.isEmpty()) {
            Set<String> names = existingSearchIndexNames(collection);
            List<String> dropped = new ArrayList<>(2);
            for (String searchIndex : searchIndexes) {
                if (names.contains(searchIndex)) {
                    collection.dropSearchIndex(searchIndex);
                    dropped.add(searchIndex);
                }
            }
            // MongoDB drops a search index in the background, so wait until it is gone, or a recreate fails
            awaitDropped(collection, dropped, entityType);
            return;
        }
        AbstractMongoCollectionsCreator.TextIndexDefinition textIndex = AbstractMongoCollectionsCreator.textIndexDefinition(entity, collection.getNamespace().getCollectionName());
        Document existing = textIndex == null ? null : existingTextIndex(collection);
        if (existing != null) {
            collection.dropIndex(existing.getString(NAME));
        }
    }

    /**
     * Waits until the search and vector search indexes of the entity exist and are queryable. Other search
     * indexes of the collection are not waited for, and an index MongoDB failed to build fails the call.
     *
     * @param entityType The entity type
     */
    @Override
    public void sync(Class<?> entityType) {
        RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(entityType);
        List<String> searchIndexes = searchIndexNames(entity);
        if (searchIndexes.isEmpty()) {
            // a $text index is maintained with the writes
            return;
        }
        MongoCollection<Document> collection = collection(entity);
        long deadline = System.nanoTime() + SYNC_TIMEOUT.toNanos();
        while (!isQueryable(collection, searchIndexes, entityType)) {
            if (System.nanoTime() > deadline) {
                throw new DataAccessException("The search indexes " + searchIndexes + " of " + entityType.getName() + " did not become queryable within " + SYNC_TIMEOUT);
            }
            pause("Interrupted while waiting for the search indexes of " + entityType.getName());
        }
    }

    /**
     * @return Whether every expected index is listed, ready and queryable
     * @throws DataAccessException When MongoDB failed to build one of them, which waiting does not change
     */
    static boolean isQueryable(MongoCollection<Document> collection, List<String> searchIndexes, Class<?> entityType) {
        Map<String, Document> listed = new HashMap<>();
        for (Document index : collection.listSearchIndexes()) {
            listed.put(index.getString(NAME), index);
        }
        boolean ready = true;
        for (String name : searchIndexes) {
            Document index = listed.get(name);
            if (index == null) {
                // not created yet, or not listed yet right after its creation
                ready = false;
            } else if ("FAILED".equals(index.getString(STATUS))) {
                throw new DataAccessException("The search index " + name + " of " + entityType.getName() + " failed to build: " + index.get("message"));
            } else if (!"READY".equals(index.getString(STATUS)) || !Boolean.TRUE.equals(index.getBoolean("queryable"))) {
                ready = false;
            }
        }
        return ready;
    }

    /**
     * @return The names of the search index and the vector search index of the entity, empty for a {@code $text} entity
     */
    static List<String> searchIndexNames(RuntimePersistentEntity<?> entity) {
        List<String> names = new ArrayList<>(2);
        AbstractMongoCollectionsCreator.SearchIndexDefinition searchIndex = AbstractMongoCollectionsCreator.searchIndexDefinition(entity);
        if (searchIndex != null) {
            names.add(searchIndex.name());
        }
        // an entity without search fields can still have a vector index
        AbstractMongoCollectionsCreator.VectorIndexDefinition vectorIndex = AbstractMongoCollectionsCreator.vectorIndexDefinition(entity);
        if (vectorIndex != null) {
            names.add(vectorIndex.name());
        }
        return names;
    }

    private static void createIgnoringConcurrent(Runnable creation) {
        try {
            creation.run();
        } catch (MongoCommandException e) {
            if (!AbstractMongoCollectionsCreator.isIndexAlreadyExists(e)) {
                throw e;
            }
            // created by another instance after the check
        }
    }

    private static void awaitDropped(MongoCollection<Document> collection, List<String> dropped, Class<?> entityType) {
        long deadline = System.nanoTime() + SYNC_TIMEOUT.toNanos();
        while (!dropped.isEmpty() && existingSearchIndexNames(collection).stream().anyMatch(dropped::contains)) {
            if (System.nanoTime() > deadline) {
                throw new DataAccessException("The search indexes of " + entityType.getName() + " were not dropped within " + SYNC_TIMEOUT);
            }
            pause("Interrupted while waiting for the search indexes of " + entityType.getName() + " to be dropped");
        }
    }

    private static void pause(String interruptedMessage) {
        try {
            Thread.sleep(250);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DataAccessException(interruptedMessage, e);
        }
    }

    private MongoCollection<Document> collection(RuntimePersistentEntity<?> entity) {
        return mongoClient.getDatabase(databaseNameProvider.provide(entity)).getCollection(collectionNameProvider.provide(entity));
    }

    private MongoCollection<Document> ensureCollection(RuntimePersistentEntity<?> entity) {
        MongoDatabase database = mongoClient.getDatabase(databaseNameProvider.provide(entity));
        String name = collectionNameProvider.provide(entity);
        boolean exists = false;
        for (String collection : database.listCollectionNames()) {
            if (collection.equals(name)) {
                exists = true;
                break;
            }
        }
        if (!exists) {
            try {
                database.createCollection(name);
            } catch (MongoCommandException e) {
                if (e.getErrorCode() != NAMESPACE_EXISTS) {
                    throw e;
                }
                // created by another instance after the check
            }
        }
        return database.getCollection(name);
    }

    private static Set<String> existingSearchIndexNames(MongoCollection<Document> collection) {
        Set<String> names = new HashSet<>();
        for (Document index : collection.listSearchIndexes()) {
            names.add(index.getString(NAME));
        }
        return names;
    }

    /**
     * @return The text index of the collection whatever its name, like the startup creator finds it, or {@code null}
     */
    @Nullable
    private static Document existingTextIndex(MongoCollection<Document> collection) {
        for (Document index : collection.listIndexes()) {
            if (AbstractMongoCollectionsCreator.isTextIndex(index)) {
                return index;
            }
        }
        return null;
    }
}
