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
package io.micronaut.data.mongodb.operations;

import com.mongodb.MongoCommandException;
import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.client.model.Collation;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.InsertOneOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.result.UpdateResult;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.util.SupplierUtil;
import io.micronaut.data.annotation.Embeddable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.Projection;
import io.micronaut.data.document.mongo.MongoAnnotations;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.mongodb.operations.options.MongoAggregationOptions;
import io.micronaut.data.mongodb.operations.options.MongoFindOptions;
import io.micronaut.data.mongodb.operations.options.MongoOptionsUtils;
import io.micronaut.data.operations.HintsCapableRepository;
import io.micronaut.data.runtime.config.DataSettings;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.intercept.criteria.NativeHybridSearch;
import io.micronaut.data.runtime.mapper.BeanIntrospectionMapper;
import io.micronaut.data.runtime.operations.internal.AbstractRepositoryOperations;
import io.micronaut.data.runtime.query.MethodContextAwareStoredQueryDecorator;
import io.micronaut.data.runtime.query.PreparedQueryDecorator;
import io.micronaut.data.runtime.query.internal.QueryResultStoredQuery;
import io.micronaut.data.model.search.SearchQuery;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.search.SearchResult;
import io.micronaut.data.model.vector.search.Score;
import org.bson.BsonDocumentReader;
import org.bson.codecs.Codec;
import org.bson.codecs.DecoderContext;
import io.micronaut.serde.config.annotation.SerdeConfig;
import org.bson.BsonDocument;
import org.bson.BsonDocumentWrapper;
import org.bson.BsonNull;
import org.bson.BsonValue;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.conversions.Bson;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Shared implementation of Mongo sync and reactive repositories.
 *
 * @param <Dtb> The database type
 * @author Denis Stepanov
 * @since 3.3
 */
@Internal
abstract sealed class AbstractMongoRepositoryOperations<Dtb> extends AbstractRepositoryOperations
    implements HintsCapableRepository, PreparedQueryDecorator, MethodContextAwareStoredQueryDecorator, NativeHybridSearch
    permits DefaultMongoRepositoryOperations, DefaultReactiveMongoRepositoryOperations {

    protected static final BsonDocument EMPTY = new BsonDocument();
    protected static final Logger QUERY_LOG = DataSettings.QUERY_LOG;

    private static final Logger LOG = LoggerFactory.getLogger(AbstractMongoRepositoryOperations.class);
    private static final int SEARCH_STAGE_IN_TRANSACTION_CODE = 263;
    private static final Set<String> TRANSACTION_FORBIDDEN_STAGES = Set.of("$search", "$vectorSearch", "$rankFusion");

    protected final MongoCollectionNameProvider collectionNameProvider;
    protected final MongoDatabaseNameProvider databaseNameProvider;
    private final RankFusionAvailability rankFusion = new RankFusionAvailability();
    /**
     * The document field names of the version properties, cached per entity name. Concurrent first lookups may
     * each read the annotation metadata before one of them stores the result.
     */
    private final Map<String, VersionField> versionFields = new ConcurrentHashMap<>();

    /**
     * Default constructor.
     *
     * @param dateTimeProvider           The date time provider
     * @param runtimeEntityRegistry      The entity registry
     * @param conversionService          The conversion service
     * @param attributeConverterRegistry The attribute converter registry
     * @param collectionNameProvider     The collection name provider
     * @param databaseNameProvider       The database name provider
     */
    protected AbstractMongoRepositoryOperations(DateTimeProvider<Object> dateTimeProvider,
                                                RuntimeEntityRegistry runtimeEntityRegistry,
                                                DataConversionService conversionService,
                                                AttributeConverterRegistry attributeConverterRegistry,
                                                MongoCollectionNameProvider collectionNameProvider,
                                                MongoDatabaseNameProvider databaseNameProvider) {
        super(dateTimeProvider, runtimeEntityRegistry, conversionService, attributeConverterRegistry);
        this.collectionNameProvider = collectionNameProvider;
        this.databaseNameProvider = databaseNameProvider;
    }

    /**
     * MongoDB fuses a hybrid search with {@code $rankFusion} when the entity has a {@code @MongoSearchIndex},
     * the query keeps the rank constant the stage fixes at 60 and asks for no highlights, which the stage
     * does not carry.
     */
    @Override
    public boolean supportsNativeHybridSearch(SearchQuery searchQuery, RuntimePersistentEntity<?> persistentEntity) {
        if (!rankFusion.isAvailable()
            || !persistentEntity.getAnnotationMetadata().hasAnnotation(MongoAnnotations.SEARCH_INDEX)
            || searchQuery.getRankConstant() != SearchQuery.DEFAULT_RANK_CONSTANT
            || !searchQuery.getHighlightFields().isEmpty()) {
            return false;
        }
        if (searchQuery.isHighlightingDeclaredFields()) {
            for (PersistentProperty property : TextSearchSupport.searchFields(persistentEntity)) {
                if (TextSearchSupport.isHighlightable(property)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * A server before MongoDB 8.1 rejects {@code $rankFusion} as an unknown stage, and one below feature
     * compatibility version 8.1 as a feature not allowed: the hybrid searches are then fused in memory, as they
     * are on any other store, and a warning is logged once. Other failures are rethrown.
     */
    @Override
    public boolean nativeHybridSearchUnavailable(Throwable failure) {
        return rankFusion.onFailure(failure);
    }

    static void checkSearchTransaction(boolean hasActiveTransaction, List<? extends Bson> pipeline) {
        if (!hasActiveTransaction || pipeline.isEmpty()) {
            return;
        }
        BsonDocument firstStage = pipeline.get(0).toBsonDocument();
        for (String stage : TRANSACTION_FORBIDDEN_STAGES) {
            if (firstStage.containsKey(stage)) {
                throw new DataAccessException("MongoDB " + stage
                    + " aggregations cannot run inside a multi-document transaction; run the query outside @Transactional or in a non-transactional session.");
            }
        }
    }

    static RuntimeException wrapSearchException(Throwable failure) {
        MongoCommandException commandException = RankFusionAvailability.findCommandException(failure);
        if (commandException != null && commandException.getErrorCode() == SEARCH_STAGE_IN_TRANSACTION_CODE) {
            return new DataAccessException("MongoDB $search, $vectorSearch, and $rankFusion aggregations cannot run inside a multi-document transaction (error 263): "
                + commandException.getErrorMessage(), failure);
        }
        if (failure instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        String message = failure == null ? null : failure.getMessage();
        return new DataAccessException(message == null ? "MongoDB search failed" : message, failure);
    }

    protected final ReplaceOptions getReplaceOptions(AnnotationMetadata annotationMetadata) {
        return MongoOptionsUtils.buildReplaceOptions(annotationMetadata).orElseGet(ReplaceOptions::new);
    }

    protected final void checkSaveMatchedCount(AnnotationMetadata annotationMetadata,
                                               RuntimePersistentEntity<?> persistentEntity,
                                               int expected,
                                               long matched) {
        if (!persistentEntity.hasVersion() && isSaveOperation(annotationMetadata)) {
            checkOptimisticLocking(expected, matched);
        }
    }

    protected final long getModifiedOrUpsertedCount(UpdateResult updateResult) {
        return updateResult.getModifiedCount() + getUpsertedCount(updateResult);
    }

    protected final int getModifiedOrUpsertedCount(BulkWriteResult bulkWriteResult) {
        return bulkWriteResult.getModifiedCount() + bulkWriteResult.getUpserts().size();
    }

    protected final long getMatchedOrUpsertedCount(UpdateResult updateResult) {
        return updateResult.getMatchedCount() + getUpsertedCount(updateResult);
    }

    protected final int getMatchedOrUpsertedCount(BulkWriteResult bulkWriteResult) {
        return bulkWriteResult.getMatchedCount() + bulkWriteResult.getUpserts().size();
    }

    private int getUpsertedCount(UpdateResult updateResult) {
        return updateResult.getUpsertedId() == null ? 0 : 1;
    }

    private boolean isSaveOperation(AnnotationMetadata annotationMetadata) {
        return annotationMetadata.enumValue(DataMethod.NAME, DataMethod.META_MEMBER_OPERATION_TYPE, DataMethod.OperationType.class)
            .map(operationType -> operationType == DataMethod.OperationType.INSERT || operationType == DataMethod.OperationType.INSERT_RETURNING)
            .orElse(false);
    }

    protected final InsertOneOptions getInsertOneOptions(AnnotationMetadata annotationMetadata) {
        return MongoOptionsUtils.buildInsertOneOptions(annotationMetadata).orElseGet(InsertOneOptions::new);
    }

    protected final InsertManyOptions getInsertManyOptions(AnnotationMetadata annotationMetadata) {
        return MongoOptionsUtils.buildInsertManyOptions(annotationMetadata).orElseGet(InsertManyOptions::new);
    }

    protected final DeleteOptions getDeleteOptions(AnnotationMetadata annotationMetadata) {
        return MongoOptionsUtils.buildDeleteOptions(annotationMetadata, true).orElseGet(DeleteOptions::new);
    }

    protected abstract Dtb getDatabase(PersistentEntity persistentEntity, Class<?> repository);

    protected abstract CodecRegistry getCodecRegistry(Dtb database);

    protected <E, R> MongoStoredQuery<E, R> getMongoStoredQuery(StoredQuery<E, R> storedQuery) {
        if (storedQuery instanceof MongoStoredQuery<E, R> mongoStoredQuery) {
            return mongoStoredQuery;
        }
        throw new IllegalStateException("Expected for stored query to be of type: MongoStoredQuery");
    }

    protected <E, R> MongoPreparedQuery<E, R> getMongoPreparedQuery(PreparedQuery<E, R> preparedQuery) {
        if (preparedQuery instanceof MongoPreparedQuery<E, R> mongoPreparedQuery) {
            return mongoPreparedQuery;
        }
        throw new IllegalStateException("Expected for prepared query to be of type: MongoPreparedQuery");
    }

    @Override
    public <E, R> PreparedQuery<E, R> decorate(PreparedQuery<E, R> preparedQuery) {
        return new DefaultMongoPreparedQuery<>(preparedQuery);
    }

    @Override
    public <E, R> StoredQuery<E, R> decorate(MethodInvocationContext<?, ?> context, StoredQuery<E, R> storedQuery) {
        RuntimePersistentEntity<E> persistentEntity = runtimeEntityRegistry.getEntity(storedQuery.getRootEntity());
        Class<?> repositoryType = context.getTarget().getClass();
        // CodecRegistry is per MongoClient and can be memoized
        Supplier<CodecRegistry> codecRegistry = SupplierUtil.memoizedNonEmpty(() -> getCodecRegistry(getDatabase(persistentEntity, repositoryType)));
        if (storedQuery instanceof QueryResultStoredQuery<?, ?> resultStoredQuery) {
            String update = resultStoredQuery.getQueryResult().getUpdate();
            if (update != null) {
                return new DefaultMongoStoredQuery<>(storedQuery, codecRegistry, attributeConverterRegistry,
                    runtimeEntityRegistry, conversionService, persistentEntity, update);
            }
        }
        return new DefaultMongoStoredQuery<>(storedQuery, codecRegistry, attributeConverterRegistry,
            runtimeEntityRegistry, conversionService, persistentEntity);
    }

    @Nullable
    protected <R> R convertResult(PreparedQuery<?, ?> preparedQuery,
                                  CodecRegistry codecRegistry,
                                  Class<R> resultType,
                                  BsonDocument result,
                                  boolean isDtoProjection) {
        if (resultType == BsonDocument.class) {
            return (R) result;
        }
        if (result != null && isEmbeddedProjection(preparedQuery, resultType)) {
            return convertEmbeddedProjection(preparedQuery, codecRegistry, resultType, result);
        }

        Optional<R> maybeConverted = convertUsingIntrospected(preparedQuery, result, resultType);
        if (maybeConverted.isPresent()) {
            return maybeConverted.get();
        }

        BsonValue value;
        if (result == null) {
            value = BsonNull.VALUE;
        } else if (result.size() == 1) {
            value = result.values().iterator().next();
        } else if (result.size() == 2) {
            Optional<Map.Entry<String, BsonValue>> nonIdValue = result.entrySet().stream().filter(f -> !f.getKey().equals("_id")).findFirst();
            if (nonIdValue.isPresent()) {
                value = nonIdValue.get().getValue();
            } else {
                value = result.values().iterator().next();
            }
        } else if (isDtoProjection) {
            return convertDtoResult(codecRegistry, resultType, result);
        } else {
            throw new IllegalStateException("Unrecognized result: " + result);
        }
        return conversionService.convert(MongoUtils.toValue(value), resultType).orElse(null);
    }

    private <R> R convertDtoResult(CodecRegistry codecRegistry, Class<R> resultType, BsonDocument result) {
        if (resultType.equals(Object[].class)) {
            Object[] array = result.asDocument().entrySet().
                stream()
                .filter(e -> !e.getKey().equals(MongoUtils.ID))
                .map(e -> MongoUtils.toValue(e.getValue()))
                .toArray();
            return (R) array;
        }
        R dtoResult = MongoUtils.toValue(result.asDocument(), resultType, codecRegistry);
        if (resultType.isInstance(dtoResult)) {
            return dtoResult;
        }
        return conversionService.convertRequired(dtoResult, resultType);
    }

    /**
     * Checks whether the query projects an embedded property, for example {@code Address findAddressById(String id)}.
     *
     * @param preparedQuery The prepared query
     * @param resultType    The result type
     * @return true if the query result is an embedded property
     */
    protected static boolean isEmbeddedProjection(PreparedQuery<?, ?> preparedQuery, Class<?> resultType) {
        return preparedQuery.getResultDataType() == DataType.ENTITY
            && preparedQuery.getRootEntity() != resultType
            && BeanIntrospector.SHARED.findIntrospection(resultType).filter(introspection -> introspection.hasStereotype(Embeddable.class)).isPresent();
    }

    @Nullable
    private <R> R convertEmbeddedProjection(PreparedQuery<?, ?> preparedQuery,
                                            CodecRegistry codecRegistry,
                                            Class<R> resultType,
                                            BsonDocument result) {
        BsonValue embeddedValue = findEmbeddedProjectionValue(preparedQuery, result, resultType);
        if (embeddedValue == null || !embeddedValue.isDocument()) {
            // The projected embedded property is not set
            return null;
        }
        return MongoUtils.toValue(embeddedValue.asDocument(), resultType, codecRegistry);
    }

    /**
     * Finds the value of the projected embedded property. The result document holds the projected property
     * next to the implicitly included id, or only the id when the property is not set or is the embedded id itself.
     * An embedded id is never optional, so an optional projection with only the id means the property is not set.
     *
     * @param preparedQuery The prepared query
     * @param result        The result document
     * @param resultType    The embeddable type
     * @return The projected value or null if not set
     */
    @Nullable
    private BsonValue findEmbeddedProjectionValue(PreparedQuery<?, ?> preparedQuery, BsonDocument result, Class<?> resultType) {
        for (Map.Entry<String, BsonValue> entry : result.entrySet()) {
            if (!entry.getKey().equals(MongoUtils.ID)) {
                return entry.getValue();
            }
        }
        if (preparedQuery.isOptionalEmbeddedProjection()) {
            return null;
        }
        RuntimePersistentEntity<?> persistentEntity = runtimeEntityRegistry.getEntity(preparedQuery.getRootEntity());
        RuntimePersistentProperty<?> identity = persistentEntity.hasIdentity() ? persistentEntity.getIdentity() : null;
        if (identity instanceof Embedded && identity.getType() == resultType) {
            return result.get(MongoUtils.ID);
        }
        return null;
    }

    /**
     * Maps an aggregation document carrying the {@code mn_score} text score into a {@link SearchResult}.
     *
     * @param document The document, modified by removing the score field
     * @param codec The entity codec
     * @param annotationMetadata The query annotation metadata
     * @param persistentEntity The entity
     * @param <T> The entity type
     * @return The search result
     */
    protected <T> SearchResult<T> toSearchResult(BsonDocument document,
                                                 Codec<T> codec,
                                                 AnnotationMetadata annotationMetadata,
                                                 RuntimePersistentEntity<T> persistentEntity) {
        BsonValue scoreValue = document.remove(TextSearchSupport.SCORE_ALIAS);
        double score = scoreValue != null && scoreValue.isNumber() ? scoreValue.asNumber().doubleValue() : 0d;
        Map<String, List<String>> highlights = Map.of();
        Iterator<Map.Entry<String, BsonValue>> fields = document.entrySet().iterator();
        while (fields.hasNext()) {
            Map.Entry<String, BsonValue> field = fields.next();
            if (field.getKey().startsWith(TextSearchSupport.HIGHLIGHT_ALIAS_PREFIX)) {
                if (highlights.isEmpty()) {
                    highlights = new LinkedHashMap<>();
                }
                String fragment = field.getValue().isString() ? field.getValue().asString().getValue() : null;
                highlights.put(field.getKey().substring(TextSearchSupport.HIGHLIGHT_ALIAS_PREFIX.length()),
                    fragment == null || fragment.isEmpty() ? List.of() : List.of(fragment));
                fields.remove();
            }
        }
        T entity = codec.decode(new BsonDocumentReader(document), DecoderContext.builder().build());
        entity = triggerPostLoad(entity, persistentEntity, annotationMetadata);
        return SearchResult.of(entity, new Score(score), highlights);
    }

    /**
     * Attempts to convert a BSON document into an instance of the specified result type using introspection.
     * <p>
     * If the result type has been annotated with `@Introspection`, this method will attempt to use the provided
     * `BeanIntrospection` to map the BSON document onto an instance of the result type.
     * <p>
     * If the mapping fails or if no `BeanIntrospection` is found for the result type, an empty `Optional` is returned.
     *
     * @param preparedQuery The preparedQuery
     * @param result        The BSON document containing the data to be mapped
     * @param resultType    The type of the object being mapped
     * @param <R>           The type parameter representing the result type
     * @return An `Optional` containing the mapped object, or an empty `Optional` if mapping failed or no `BeanIntrospection` was found
     */
    protected <R> Optional<R> convertUsingIntrospected(PreparedQuery<?, ?> preparedQuery, BsonDocument result, Class<R> resultType) {
        Optional<BeanIntrospection<R>> introspection = BeanIntrospector.SHARED.findIntrospection(resultType);
        if (introspection.isPresent()) {
            try {
                return Optional.of(mapIntrospectedObject(preparedQuery, result, resultType));
            } catch (Exception e) {
                if (LOG.isDebugEnabled()) {
                    LOG.debug("Failed to map @Introspection annotated result. " +
                        "Now attempting to fallback and read object from the document. Error: {}", e.getMessage());
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Maps an introspected object from a BSON document.
     *
     * @param preparedQuery The prepared query
     * @param result      The BSON document containing the data to be mapped
     * @param resultType  The type of the object being mapped
     * @param <R>         The type parameter representing the result type
     * @return An instance of the specified result type, populated with data from the BSON document
     */
    private <R> R mapIntrospectedObject(PreparedQuery<?, ?> preparedQuery, BsonDocument result, Class<R> resultType) {
        List<String> projection = preparedQuery.getAnnotationMetadata().getAnnotationValuesByType(Projection.class)
            .stream()
            .flatMap(a -> a.stringValue().stream())
            .toList();
        Iterator<String> iterator = projection.iterator();
        return (new BeanIntrospectionMapper<BsonDocument, R>() {

            final BeanIntrospection<R> rootEntity = BeanIntrospection.getIntrospection((Class<R>) preparedQuery.getRootEntity());

            @Override
            @Nullable
            public Object read(BsonDocument document, String alias) {
                if (iterator.hasNext()) {
                    alias = iterator.next();
                }
                BeanProperty<R, Object> entityProperty = rootEntity.getProperty(alias).orElse(null);
                if (entityProperty != null && entityProperty.hasAnnotation(Id.class)) {
                    alias = MongoUtils.ID;
                }
                BsonValue bsonValue = document.get(alias);
                if (bsonValue == null) {
                    return null;
                }
                return MongoUtils.toValue(bsonValue);
            }

            @Override
            public ConversionService getConversionService() {
                return conversionService;
            }

        }).map(result, resultType);
    }

    protected BsonDocument association(CodecRegistry codecRegistry,
                                       Object value, RuntimePersistentEntity<Object> persistentEntity,
                                       Object child, RuntimePersistentEntity<Object> childPersistentEntity) {
        BsonDocument document = new BsonDocument();
        document.put(persistentEntity.getPersistedName(), MongoUtils.entityIdValue(conversionService, persistentEntity, value, codecRegistry));
        document.put(childPersistentEntity.getPersistedName(), MongoUtils.entityIdValue(conversionService, childPersistentEntity, child, codecRegistry));
        return document;
    }

    protected final <T> Bson createFilterIdAndVersion(RuntimePersistentEntity<T> persistentEntity, T entity, CodecRegistry codecRegistry) {
        BsonDocument bsonDocument = BsonDocumentWrapper.asBsonDocument(entity, codecRegistry);
        BsonDocument filter = new BsonDocument();
        filter.put(MongoUtils.ID, bsonDocument.get(MongoUtils.ID));
        if (persistentEntity.hasVersion()) {
            RuntimePersistentProperty<T> version = persistentEntity.getVersion();
            // We don't support naming strategy for Mongo entity properties, but the property can be renamed
            // for serialization (@MappedProperty), as the query builder does for generated queries
            String versionFieldName = versionFieldName(persistentEntity, version);
            BsonValue value = bsonDocument.get(versionFieldName);
            if (value != null) {
                filter.put(versionFieldName, value);
            }
        }
        return filter;
    }

    private String versionFieldName(RuntimePersistentEntity<?> persistentEntity, RuntimePersistentProperty<?> version) {
        VersionField versionField = versionFields.get(persistentEntity.getName());
        // compared by identity: an entity reloaded in development mode has another version property
        if (versionField == null || versionField.property() != version) {
            String name = version.getAnnotationMetadata()
                .stringValue(SerdeConfig.class, SerdeConfig.PROPERTY)
                .orElseGet(version::getName);
            versionField = new VersionField(version, name);
            versionFields.put(persistentEntity.getName(), versionField);
        }
        return versionField.name();
    }

    protected void logFind(MongoFind find) {
        if (QUERY_LOG.isDebugEnabled()) {
            StringBuilder sb = new StringBuilder("Executing Mongo 'find'");
            MongoFindOptions options = find.getOptions();
            if (options != null) {
                sb.append(" with");
                Bson filter = options.getFilter();
                sb.append(" filter: ").append(filter == null ? "{}" : filter.toBsonDocument().toJson());
                Bson sort = options.getSort();
                if (sort != null) {
                    sb.append(" sort: ").append(sort.toBsonDocument().toJson());
                }
                Bson projection = options.getProjection();
                if (projection != null) {
                    sb.append(" projection: ").append(projection.toBsonDocument().toJson());
                }
                Collation collation = options.getCollation();
                if (collation != null) {
                    sb.append(" collation: ").append(collation);
                }
            }
            QUERY_LOG.debug(sb.toString());
        }
    }

    protected void logAggregate(MongoAggregation aggregation) {
        if (QUERY_LOG.isDebugEnabled()) {
            StringBuilder sb = new StringBuilder("Executing Mongo 'aggregate'");
            sb.append(" with");
            sb.append(" pipeline: ").append(aggregation.getPipeline().stream().map(e -> e.toBsonDocument().toJson()).toList());
            MongoAggregationOptions options = aggregation.getOptions();
            if (options != null) {
                Collation collation = options.getCollation();
                if (collation != null) {
                    sb.append(" collation: ").append(collation);
                }
            }
            QUERY_LOG.debug(sb.toString());
        }
    }

    /**
     * The document field name of a version property.
     *
     * @param property The version property
     * @param name     The document field name
     */
    private record VersionField(RuntimePersistentProperty<?> property, String name) {
    }
}
