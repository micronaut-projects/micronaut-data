/*
 * Copyright 2017-2022 original authors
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

import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoDatabase;
import io.micronaut.configuration.mongo.core.AbstractMongoConfiguration;
import io.micronaut.context.BeanLocator;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.mongodb.conf.MongoDataConfiguration;
import io.micronaut.data.mongodb.conf.RequiresReactiveMongo;
import io.micronaut.data.mongodb.operations.MongoCollectionNameProvider;
import io.micronaut.data.mongodb.operations.MongoDatabaseNameProvider;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import jakarta.annotation.PostConstruct;
import org.jspecify.annotations.Nullable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * MongoDB's reactive collections creator.
 *
 * @author Denis Stepanov
 * @since 3.3
 */
@Context
@Internal
@RequiresReactiveMongo
@Requires(property = MongoDataConfiguration.CREATE_COLLECTIONS_PROPERTY, value = StringUtils.TRUE)
public final class MongoReactiveCollectionsCreator extends AbstractMongoCollectionsCreator<MongoDatabase> {

    @PostConstruct
    void initialize(BeanLocator beanLocator,
                    RuntimeEntityRegistry runtimeEntityRegistry,
                    List<AbstractMongoConfiguration> mongoConfigurations,
                    MongoCollectionNameProvider mongoCollectionNameProvider) {

        super.initialize(runtimeEntityRegistry, mongoConfigurations, mongoConfiguration -> {
            MongoClient mongoClient = getMongoFactory(MongoClient.class, beanLocator, mongoConfiguration);
            MongoDatabaseNameProvider mongoDatabaseNameProvider = getMongoFactory(MongoDatabaseNameProvider.class, beanLocator, mongoConfiguration);
            Map<String, Set<String>> databaseCollections = new HashMap<>();
            return new DatabaseOperations<>() {

                @Override
                public String getDatabaseName(MongoDatabase database) {
                    return database.getName();
                }

                @Override
                public MongoDatabase find(PersistentEntity persistentEntity) {
                    return mongoClient.getDatabase(mongoDatabaseNameProvider.provide(persistentEntity));
                }

                @Override
                public Set<String> listCollectionNames(MongoDatabase database) {
                    return databaseCollections.computeIfAbsent(database.getName(), s -> Flux.from(database.listCollectionNames()).collect(Collectors.toSet()).block());
                }

                @Override
                public void createCollection(MongoDatabase database, String collection) {
                    Mono.from(database.createCollection(collection)).block();
                }

                @Override
                public org.bson.@Nullable Document findTextIndex(MongoDatabase database, String collection) {
                    return Flux.from(database.getCollection(collection).listIndexes())
                        .filter(AbstractMongoCollectionsCreator::isTextIndex)
                        .next()
                        .block();
                }

                @Override
                public void createTextIndex(MongoDatabase database, String collection, TextIndexDefinition definition) {
                    Mono.from(database.getCollection(collection).createIndex(definition.keys(), definition.options())).block();
                }

                @Override
                public Set<String> listSearchIndexNames(MongoDatabase database, String collection) {
                    Set<String> names = Flux.from(database.getCollection(collection).listSearchIndexes())
                        .<String>handle((index, sink) -> {
                            String name = index.getString("name");
                            if (name != null) {
                                sink.next(name);
                            }
                        })
                        .collect(Collectors.toSet())
                        .block();
                    return names == null ? Set.of() : names;
                }

                @Override
                public org.bson.@Nullable Document findSearchIndex(MongoDatabase database, String collection, String name) {
                    return Flux.from(database.getCollection(collection).listSearchIndexes().name(name)).next().block();
                }

                @Override
                public void createSearchIndex(MongoDatabase database, String collection, SearchIndexDefinition definition) {
                    Mono.from(database.getCollection(collection).createSearchIndex(definition.name(), definition.definition())).block();
                }

                @Override
                public void createVectorIndex(MongoDatabase database, String collection, VectorIndexDefinition definition) {
                    Flux.from(database.getCollection(collection).createSearchIndexes(List.of(definition.model()))).blockLast();
                }
            };
        }, mongoCollectionNameProvider);
    }

}
