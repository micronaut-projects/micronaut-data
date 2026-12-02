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

import io.micronaut.configuration.mongo.core.AbstractMongoConfiguration;
import io.micronaut.configuration.mongo.core.DefaultMongoConfiguration;
import io.micronaut.configuration.mongo.core.NamedMongoConfiguration;
import io.micronaut.context.BeanLocator;
import io.micronaut.context.Qualifier;
import io.micronaut.context.annotation.Context;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import com.mongodb.MongoCommandException;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.SearchIndexModel;
import com.mongodb.client.model.SearchIndexType;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.data.mongodb.annotation.MongoSearchIndex;
import com.mongodb.client.model.Indexes;
import io.micronaut.data.annotation.search.Language;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.SearchWeight;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.serde.config.annotation.SerdeConfig;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.jspecify.annotations.Nullable;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.naming.NamingStrategy;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.mongodb.operations.MongoCollectionNameProvider;
import io.micronaut.inject.qualifiers.Qualifiers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * MongoDB's collections creator.
 *
 * @param <Dtbs> The MongoDB database type
 * @author Denis Stepanov
 * @since 3.3
 */
@Context
@Internal
public class AbstractMongoCollectionsCreator<Dtbs> {
    private static final Logger LOG = LoggerFactory.getLogger(AbstractMongoCollectionsCreator.class);
    // CommandNotFound, CommandNotSupported, SearchNotEnabled, "only allowed on MongoDB Atlas" and the unrecognized
    // $listSearchIndexes stage of a server before 6.0.7: a deployment without MongoDB Search
    private static final Set<Integer> SEARCH_UNAVAILABLE_CODES = Set.of(59, 115, 31082, 6047401, 40324);
    // IndexAlreadyExists: a search index of that name was created between the check and the creation
    private static final int INDEX_ALREADY_EXISTS = 68;
    // the languages MongoDB Search has a lucene.<language> analyzer for
    private static final Set<String> LANGUAGE_ANALYZERS = Set.of("arabic", "armenian", "basque", "bengali", "brazilian", "bulgarian",
        "catalan", "chinese", "cjk", "czech", "danish", "dutch", "english", "finnish", "french", "galician", "german", "greek", "hindi",
        "hungarian", "indonesian", "irish", "italian", "japanese", "korean", "kuromoji", "latvian", "lithuanian", "morfologik", "nori",
        "norwegian", "persian", "polish", "portuguese", "romanian", "russian", "smartcn", "sorani", "spanish", "swedish", "thai",
        "turkish", "ukrainian");
    // the field MongoDB reads a document's language from when the text index names none
    private static final String DEFAULT_LANGUAGE_OVERRIDE = "language";
    private static final String VECTOR = "vector";
    private static final String FIELDS = "fields";

    /**
     * Get MongoDB database factory.
     *
     * @param mongoFactoryClass  The factory class
     * @param beanLocator        The bean locator
     * @param mongoConfiguration The configurtion
     * @param <M>                The mongo factory type
     * @return THe factory instance.
     */
    protected <M> M getMongoFactory(Class<M> mongoFactoryClass, BeanLocator beanLocator, AbstractMongoConfiguration mongoConfiguration) {
        if (mongoConfiguration instanceof DefaultMongoConfiguration) {
            return beanLocator.getBean(mongoFactoryClass);
        } else if (mongoConfiguration instanceof NamedMongoConfiguration namedMongoConfiguration) {
            Qualifier<M> qualifier = Qualifiers.byName(namedMongoConfiguration.getServerName());
            return beanLocator.getBean(mongoFactoryClass, qualifier);
        } else {
            throw new IllegalStateException("Cannot get MongoDB client for unrecognized configuration: " + mongoConfiguration);
        }
    }

    /**
     * Initialize the collections.
     *
     * @param runtimeEntityRegistry      The entity registry
     * @param mongoConfigurations        The configuration
     * @param databaseOperationsProvider The database provider
     * @param mongoCollectionNameProvider The Mongo collection name provider
     */
    protected void initialize(RuntimeEntityRegistry runtimeEntityRegistry,
                              List<AbstractMongoConfiguration> mongoConfigurations,
                              DatabaseOperationsProvider<Dtbs> databaseOperationsProvider,
                              MongoCollectionNameProvider mongoCollectionNameProvider) {

        for (AbstractMongoConfiguration mongoConfiguration : mongoConfigurations) {
            // TODO: different initializer per conf
            Collection<BeanIntrospection<Object>> introspections = BeanIntrospector.SHARED.findIntrospections(MappedEntity.class);
            PersistentEntity[] entities = introspections.stream()
                    // filter out inner / internal / abstract(MappedSuperClass) classes
                    .filter(i -> !i.getBeanType().getName().contains("$"))
                    .filter(i -> !Modifier.isAbstract(i.getBeanType().getModifiers()))
                    .map(e -> runtimeEntityRegistry.getEntity(e.getBeanType())).toArray(PersistentEntity[]::new);

            DatabaseOperations<Dtbs> databaseOperations = databaseOperationsProvider.get(mongoConfiguration);

            for (PersistentEntity entity : entities) {
                Dtbs database = databaseOperations.find(entity);
                Set<String> collections = databaseOperations.listCollectionNames(database);
                String persistedName = mongoCollectionNameProvider.provide(entity);
                if (collections.add(persistedName)) {
                    if (LOG.isInfoEnabled()) {
                        LOG.info("Creating collection: {} in database: {}", persistedName, databaseOperations.getDatabaseName(database));
                    }
                    databaseOperations.createCollection(database, persistedName);
                }
                createIndexes(databaseOperations, database, persistedName, entity);
                for (PersistentProperty persistentProperty : entity.getPersistentProperties()) {
                    if (persistentProperty instanceof Association association) {
                        Optional<Association> inverseSide = association.getInverseSide().map(Function.identity());
                        if (association.getKind() == Relation.Kind.MANY_TO_MANY || association.isForeignKey() && !inverseSide.isPresent()) {
                            Association owningAssociation = inverseSide.orElse(association);
                            NamingStrategy namingStrategy = association.getOwner().getNamingStrategy();
                            String joinCollectionName = namingStrategy.mappedName(owningAssociation);
                            if (collections.add(joinCollectionName)) {
                                if (LOG.isInfoEnabled()) {
                                    LOG.info("Creating collection: {} in database: {}", persistedName, databaseOperations.getDatabaseName(database));
                                }
                                databaseOperations.createCollection(database, joinCollectionName);
                            }
                        }
                    }
                }

            }
        }

    }

    /**
     * Creates the full-text index of the entity, a MongoDB Search index or a text index, and, for an entity
     * with a {@code @MongoSearchIndex}, its vector search index, which does not need any search field.
     */
    private void createIndexes(DatabaseOperations<Dtbs> databaseOperations, Dtbs database, String collection, PersistentEntity entity) {
        SearchIndexDefinition searchIndex = searchIndexDefinition(entity);
        VectorIndexDefinition vectorIndex = vectorIndexDefinition(entity);
        if (searchIndex != null && vectorIndex != null && searchIndex.name().equals(vectorIndex.name())) {
            throw new IllegalStateException("Search index and vector index on entity [" + entity.getName()
                + "] must have different names, but both use [" + searchIndex.name() + "]");
        }
        if (searchIndex != null) {
            createSearchIndex(databaseOperations, database, collection, searchIndex);
        } else {
            TextIndexDefinition textIndex = textIndexDefinition(entity, collection);
            if (textIndex != null) {
                ensureTextIndex(databaseOperations, database, collection, textIndex);
            }
        }
        if (vectorIndex != null) {
            createVectorIndex(databaseOperations, database, collection, vectorIndex);
        }
    }

    private void createSearchIndex(DatabaseOperations<Dtbs> databaseOperations, Dtbs database, String collection, SearchIndexDefinition searchIndex) {
        try {
            if (databaseOperations.listSearchIndexNames(database, collection).contains(searchIndex.name())) {
                return;
            }
            if (LOG.isInfoEnabled()) {
                LOG.info("Creating search index: {} on collection: {} in database: {}", searchIndex.name(), collection, databaseOperations.getDatabaseName(database));
            }
            databaseOperations.createSearchIndex(database, collection, searchIndex);
        } catch (MongoCommandException e) {
            if (isIndexAlreadyExists(e)) {
                // another instance starting at the same time created it after the check
                LOG.debug("Search index: {} on collection: {} was created concurrently", searchIndex.name(), collection);
                return;
            }
            if (!SEARCH_UNAVAILABLE_CODES.contains(e.getErrorCode())) {
                // an invalid definition, such as an unknown analyzer, must not leave the application without its index
                throw e;
            }
            // Search indexes exist on Atlas and the Atlas local deployment only
            LOG.warn("Cannot create search index: {} on collection: {}; MongoDB Search is not available on this deployment: {}", searchIndex.name(), collection, e.getErrorMessage());
        }
    }

    /**
     * Creates the vector search index unless the collection has a search index of that name. An existing index is
     * kept as it is, like the text index: a changed dimension or similarity is only reported, and applies once the
     * index is dropped.
     */
    private void createVectorIndex(DatabaseOperations<Dtbs> databaseOperations, Dtbs database, String collection, VectorIndexDefinition vectorIndex) {
        try {
            Document existing = databaseOperations.findSearchIndex(database, collection, vectorIndex.name());
            if (existing != null) {
                if (!vectorIndex.matches(existing) && LOG.isWarnEnabled()) {
                    LOG.warn("Vector search index: {} on collection: {} in database: {} does not match the vector properties, dimensions or similarity of the entity and is kept as it is; drop it to have it created again",
                        vectorIndex.name(), collection, databaseOperations.getDatabaseName(database));
                }
                return;
            }
            if (LOG.isInfoEnabled()) {
                LOG.info("Creating vector search index: {} on collection: {} in database: {}", vectorIndex.name(), collection, databaseOperations.getDatabaseName(database));
            }
            databaseOperations.createVectorIndex(database, collection, vectorIndex);
        } catch (MongoCommandException e) {
            if (isIndexAlreadyExists(e)) {
                LOG.debug("Vector search index: {} on collection: {} was created concurrently", vectorIndex.name(), collection);
                return;
            }
            if (!SEARCH_UNAVAILABLE_CODES.contains(e.getErrorCode())) {
                // an invalid definition, such as a dimension Atlas rejects, must not leave the application without its index
                throw e;
            }
            LOG.warn("Cannot create vector search index: {} on collection: {}; MongoDB Search is not available on this deployment: {}", vectorIndex.name(), collection, e.getErrorMessage());
        }
    }

    /**
     * Describes the vector search index of an entity annotated with {@code @MongoSearchIndex}: one
     * {@code vector} field per {@link Vector} property, with the dimension declared by
     * {@code @Column(length)}.
     *
     * @param entity The entity
     * @return The definition, or {@code null} when the entity has no vector property with a dimension
     */
    @Nullable
    static VectorIndexDefinition vectorIndexDefinition(PersistentEntity entity) {
        AnnotationMetadata annotationMetadata = entity.getAnnotationMetadata();
        if (!annotationMetadata.hasAnnotation(MongoSearchIndex.class)) {
            return null;
        }
        String similarity = annotationMetadata.enumValue(MongoSearchIndex.class, MongoSearchIndex.MEMBER_SIMILARITY, MongoSearchIndex.Similarity.class)
            .orElse(MongoSearchIndex.Similarity.COSINE)
            .indexValue();
        Map<String, Integer> dimensions = new LinkedHashMap<>();
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property.isAssignable(Vector.class)) {
                int length = property.getAnnotationMetadata().intValue("jakarta.persistence.Column", "length").orElse(-1);
                if (length <= 0) {
                    LOG.warn("Vector property {} of {} declares no @Column(length), which the vector search index needs as its dimension; it is not indexed", property.getName(), entity.getName());
                    continue;
                }
                dimensions.put(persistedFieldName(property), length);
            }
        }
        if (dimensions.isEmpty()) {
            return null;
        }
        String name = annotationMetadata.stringValue(MongoSearchIndex.class, MongoSearchIndex.MEMBER_VECTOR_INDEX)
            .filter(n -> !n.isEmpty())
            .orElse(VECTOR);
        return new VectorIndexDefinition(name, similarity, dimensions);
    }

    /**
     * Describes the search index of a {@link Searchable} entity annotated with {@code @MongoSearchIndex}.
     *
     * @param entity The entity
     * @return The definition, or {@code null} when the entity has no search index
     */
    @Nullable
    static SearchIndexDefinition searchIndexDefinition(PersistentEntity entity) {
        AnnotationMetadata annotationMetadata = entity.getAnnotationMetadata();
        if (!annotationMetadata.hasAnnotation(MongoSearchIndex.class)) {
            return null;
        }
        List<PersistentProperty> fields = TextSearchSupport.searchFields(entity);
        if (fields.isEmpty()) {
            return null;
        }
        String analyzer = annotationMetadata.stringValue(MongoSearchIndex.class, MongoSearchIndex.MEMBER_ANALYZER)
            .filter(a -> !a.isEmpty())
            .orElseGet(() -> analyzerFor(TextSearchSupport.resolveLanguage(entity)));
        String name = annotationMetadata.stringValue(MongoSearchIndex.class, MongoSearchIndex.MEMBER_NAME)
            .filter(n -> !n.isEmpty())
            .orElse("default");
        boolean dynamic = annotationMetadata.booleanValue(MongoSearchIndex.class, MongoSearchIndex.MEMBER_DYNAMIC).orElse(false);
        return new SearchIndexDefinition(name, analyzer, dynamic, fields.stream().map(AbstractMongoCollectionsCreator::persistedFieldName).toList());
    }

    /**
     * Maps a {@link Searchable#language()} to the Lucene language analyzer of MongoDB Search.
     *
     * @param language The language
     * @return The analyzer name
     */
    static String analyzerFor(String language) {
        String lower = language.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "none", "standard" -> "lucene.standard";
            case "simple" -> "lucene.simple";
            default -> {
                if (!LANGUAGE_ANALYZERS.contains(lower)) {
                    throw new IllegalStateException("MongoDB Search has no analyzer for language '" + language
                        + "'; set @MongoSearchIndex(analyzer) to one of its analyzers");
                }
                yield "lucene." + lower;
            }
        };
    }

    /**
     * Creates the text index of a searchable entity unless the collection has one. A collection holds at most
     * one text index, whatever its name, so an existing one is kept as it is: rebuilding a text index is costly
     * and the database refuses a second one, so a changed mapping is only reported, and applies once the
     * existing index is dropped.
     *
     * @param databaseOperations The database operations
     * @param database The database
     * @param collection The collection
     * @param textIndex The text index the entity declares
     */
    private void ensureTextIndex(DatabaseOperations<Dtbs> databaseOperations, Dtbs database, String collection, TextIndexDefinition textIndex) {
        Document existing = databaseOperations.findTextIndex(database, collection);
        if (existing == null) {
            if (LOG.isInfoEnabled()) {
                LOG.info("Creating text index: {} on collection: {} in database: {}", textIndex.name(), collection, databaseOperations.getDatabaseName(database));
            }
            databaseOperations.createTextIndex(database, collection, textIndex);
        } else if (!textIndex.matches(existing) && LOG.isWarnEnabled()) {
            LOG.warn("Text index: {} on collection: {} in database: {} does not match the @SearchField fields, weights or language of the entity and is kept as it is; drop it to have it created again",
                existing.get("name"), collection, databaseOperations.getDatabaseName(database));
        }
    }

    /**
     * Describes the text index of a {@link Searchable} entity.
     *
     * @param entity The entity
     * @param collection The collection name
     * @return The definition, or {@code null} when the entity is not searchable
     */
    @Nullable
    static TextIndexDefinition textIndexDefinition(PersistentEntity entity, String collection) {
        if (!entity.getAnnotationMetadata().hasAnnotation(Searchable.class)) {
            return null;
        }
        List<PersistentProperty> fields = TextSearchSupport.searchFields(entity);
        if (fields.isEmpty()) {
            return null;
        }
        Map<String, Integer> weights = new LinkedHashMap<>();
        for (PersistentProperty field : fields) {
            SearchWeight searchWeight = TextSearchSupport.searchFieldWeight(field.getAnnotationMetadata());
            int weight = searchWeight == null ? 1 : searchWeight.numericWeight();
            weights.put(persistedFieldName(field), weight);
        }
        String languageOverride = entity.getPersistentProperties().stream()
            .filter(p -> p.getAnnotationMetadata().hasAnnotation(Language.class))
            .map(AbstractMongoCollectionsCreator::persistedFieldName)
            .findFirst()
            .orElse(null);
        String name = entity.getAnnotationMetadata().stringValue(Searchable.class, "name")
            .filter(n -> !n.isEmpty())
            .orElse(collection + "_text");
        return new TextIndexDefinition(name, weights, TextSearchSupport.resolveLanguage(entity), languageOverride);
    }

    /**
     * @param index An index description from {@code listIndexes}
     * @return True if it is a text index, whose key holds the {@code _fts} field
     */
    static boolean isTextIndex(Document index) {
        Object key = index.get("key");
        return key instanceof Document keyDocument && keyDocument.containsKey("_fts");
    }

    /**
     * @param e The failure of a search index creation
     * @return Whether the index exists, created by another instance after this one checked
     */
    static boolean isIndexAlreadyExists(MongoCommandException e) {
        return e.getErrorCode() == INDEX_ALREADY_EXISTS;
    }

    private static String persistedFieldName(PersistentProperty property) {
        return property.getAnnotationMetadata().stringValue(SerdeConfig.class, SerdeConfig.PROPERTY).orElseGet(property::getName);
    }

    /**
     * A MongoDB vector search index over the {@link Vector} properties of an entity.
     *
     * @param name The index name
     * @param similarity The similarity: {@code cosine}, {@code euclidean} or {@code dotProduct}
     * @param dimensions The dimension of every indexed field, by field name
     */
    public record VectorIndexDefinition(String name,
                                        String similarity,
                                        Map<String, Integer> dimensions) {

        /**
         * @return The index definition
         */
        public Bson definition() {
            List<Document> fields = new java.util.ArrayList<>(dimensions.size());
            for (Map.Entry<String, Integer> field : dimensions.entrySet()) {
                fields.add(new Document("type", VECTOR)
                    .append("path", field.getKey())
                    .append("numDimensions", field.getValue())
                    .append("similarity", similarity));
            }
            return new Document(FIELDS, fields);
        }

        /**
         * Whether an existing vector search index has the fields, dimensions and similarity of this definition.
         *
         * @param index The index description from {@code $listSearchIndexes}
         * @return True if the existing index indexes the same vector fields the same way
         */
        public boolean matches(Document index) {
            Object latest = index.get("latestDefinition");
            if (!(latest instanceof Document latestDefinition)) {
                return false;
            }
            Map<String, Integer> existingDimensions = new LinkedHashMap<>();
            for (Object field : latestDefinition.getList(FIELDS, Object.class, List.of())) {
                if (!(field instanceof Document fieldDocument) || !VECTOR.equals(fieldDocument.get("type"))) {
                    continue;
                }
                if (!similarity.equals(fieldDocument.get("similarity")) || !(fieldDocument.get("numDimensions") instanceof Number numDimensions)) {
                    return false;
                }
                existingDimensions.put(fieldDocument.getString("path"), numDimensions.intValue());
            }
            return existingDimensions.equals(dimensions);
        }

        /**
         * @return The index model, of the {@code vectorSearch} type
         */
        public SearchIndexModel model() {
            return new SearchIndexModel(name, definition(), SearchIndexType.vectorSearch());
        }
    }

    /**
     * A MongoDB Search index over the search fields of an entity.
     *
     * @param name The index name
     * @param analyzer The analyzer of the string fields
     * @param dynamic Whether the remaining fields are mapped dynamically
     * @param fields The indexed field names
     */
    public record SearchIndexDefinition(String name,
                                        String analyzer,
                                        boolean dynamic,
                                        List<String> fields) {

        /**
         * @return The index definition
         */
        public Bson definition() {
            Document fieldMappings = new Document();
            for (String field : fields) {
                fieldMappings.append(field, new Document("type", "string").append("analyzer", analyzer));
            }
            return new Document("analyzer", analyzer)
                .append("mappings", new Document("dynamic", dynamic).append(FIELDS, fieldMappings));
        }
    }

    /**
     * A MongoDB text index over the search fields of an entity.
     *
     * @param name The index name
     * @param weights The indexed field names with their weights
     * @param defaultLanguage The default language
     * @param languageOverride The field holding the per-document language, or {@code null}
     */
    public record TextIndexDefinition(String name,
                                      Map<String, Integer> weights,
                                      String defaultLanguage,
                                      @Nullable String languageOverride) {

        /**
         * Whether an existing text index indexes the same fields with the same weights and languages.
         *
         * @param index A text index description from {@code listIndexes}
         * @return True if the index matches this definition, whatever its name
         */
        public boolean matches(Document index) {
            Map<String, Integer> indexWeights = new LinkedHashMap<>();
            if (index.get("weights") instanceof Document weightsDocument) {
                weightsDocument.forEach((field, weight) -> indexWeights.put(field, weight instanceof Number n ? n.intValue() : null));
            }
            String indexLanguage = index.get("default_language") instanceof String language ? language : TextSearchSupport.DEFAULT_LANGUAGE;
            String indexOverride = index.get("language_override") instanceof String override ? override : DEFAULT_LANGUAGE_OVERRIDE;
            return indexWeights.equals(weights)
                && indexLanguage.equals(defaultLanguage)
                && indexOverride.equals(languageOverride == null ? DEFAULT_LANGUAGE_OVERRIDE : languageOverride);
        }

        /**
         * @return The index keys
         */
        public Bson keys() {
            return Indexes.compoundIndex(weights.keySet().stream().map(Indexes::text).toList());
        }

        /**
         * @return The index options
         */
        public IndexOptions options() {
            IndexOptions options = new IndexOptions()
                .name(name)
                .weights(new Document(new LinkedHashMap<>(weights)))
                .defaultLanguage(defaultLanguage);
            if (languageOverride != null) {
                options.languageOverride(languageOverride);
            }
            return options;
        }
    }

    /**
     * The MongoDB database operations provider.
     *
     * @param <Dtbs> The database type
     */
    interface DatabaseOperationsProvider<Dtbs> {

        /**
         * Gets {@link DatabaseOperations} for given configuration.
         *
         * @param mongoConfiguration The mongo configuration
         * @return The database operations
         */
        DatabaseOperations<Dtbs> get(AbstractMongoConfiguration mongoConfiguration);

    }

    /**
     * The MongoDB database operations.
     *
     * @param <Dtbs> The database type
     */
    interface DatabaseOperations<Dtbs> {

        /**
         * Get database name.
         *
         * @param database The database
         * @return The name
         */
        String getDatabaseName(Dtbs database);

        /**
         * Find database that should be used for the given persistent entity.
         *
         * @param persistentEntity The persistent entity
         * @return The database
         */
        Dtbs find(PersistentEntity persistentEntity);

        /**
         * List collections in the given database.
         *
         * @param database The database
         * @return The collections
         */
        Set<String> listCollectionNames(Dtbs database);

        /**
         * Create a collection in the given database.
         *
         * @param database   The database
         * @param collection The collection
         */
        void createCollection(Dtbs database, String collection);

        /**
         * Finds the text index of the collection, under any name.
         *
         * @param database The database
         * @param collection The collection
         * @return The index description from {@code listIndexes}, or {@code null} when the collection has no text index
         */
        @Nullable
        Document findTextIndex(Dtbs database, String collection);

        /**
         * Create the text index of a searchable entity.
         *
         * @param database The database
         * @param collection The collection
         * @param definition The index definition
         */
        void createTextIndex(Dtbs database, String collection, TextIndexDefinition definition);

        /**
         * List the search index names of a collection.
         *
         * @param database The database
         * @param collection The collection
         * @return The search index names
         */
        Set<String> listSearchIndexNames(Dtbs database, String collection);

        /**
         * Finds a search index of a collection by name.
         *
         * @param database The database
         * @param collection The collection
         * @param name The index name
         * @return The index description from {@code $listSearchIndexes}, with its {@code latestDefinition}, or {@code null}
         */
        @Nullable
        Document findSearchIndex(Dtbs database, String collection, String name);

        /**
         * Create the search index of a searchable entity.
         *
         * @param database The database
         * @param collection The collection
         * @param definition The index definition
         */
        void createSearchIndex(Dtbs database, String collection, SearchIndexDefinition definition);

        /**
         * Create the vector search index of an entity.
         *
         * @param database The database
         * @param collection The collection
         * @param definition The index definition
         */
        void createVectorIndex(Dtbs database, String collection, VectorIndexDefinition definition);
    }

}
