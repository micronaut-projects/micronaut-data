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
package io.micronaut.data.mongodb.serde;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.type.Argument;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.document.serde.CustomConverterDeserializer;
import io.micronaut.data.document.serde.IdDeserializer;
import io.micronaut.data.document.serde.IdPropertyNamingStrategy;
import io.micronaut.data.document.serde.OneRelationDeserializer;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import io.micronaut.data.mongodb.conf.MongoDataConfiguration;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.bson.BsonReaderDecoder;
import io.micronaut.serde.bson.custom.CodecBsonDecoder;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.reference.PropertyReference;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.bson.codecs.BsonDocumentCodec;
import org.bson.codecs.Codec;
import org.bson.codecs.configuration.CodecRegistry;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Collection;
import java.util.Optional;

/**
 * The Micronaut Data's Serde's {@link Deserializer.DecoderContext}.
 *
 * @author Denis Stepanov
 * @since 3.3
 */
@Internal
final class DataDecoderContext implements Deserializer.DecoderContext {

    private static final Argument<BsonValue> BSON_VALUE = Argument.of(BsonValue.class);

    private final MongoDataConfiguration mongoDataConfiguration;
    private final AttributeConverterRegistry attributeConverterRegistry;
    private final Deserializer.DecoderContext parent;
    private final CodecRegistry codecRegistry;
    // The decoders are stateless and created on first use, not while the registry is still building codecs
    @SuppressWarnings("java:S3077")
    @Nullable
    private volatile CodecBsonDecoder<BsonDocument> documentDecoder;
    @SuppressWarnings("java:S3077")
    @Nullable
    private volatile CodecBsonDecoder<BsonValue> valueDecoder;

    /**
     * Default constructor.
     *
     * @param mongoDataConfiguration     The Mongo data configuration
     * @param attributeConverterRegistry The attributeConverterRegistry
     * @param parent                     The parent context
     * @param codecRegistry              The codec registry
     */
    DataDecoderContext(MongoDataConfiguration mongoDataConfiguration,
                       AttributeConverterRegistry attributeConverterRegistry,
                       Deserializer.DecoderContext parent,
                       CodecRegistry codecRegistry) {
        this.mongoDataConfiguration = mongoDataConfiguration;
        this.attributeConverterRegistry = attributeConverterRegistry;
        this.parent = parent;
        this.codecRegistry = codecRegistry;
    }

    @Override
    @Nullable
    public <B, P> PropertyReference<@NonNull B, @NonNull P> resolveReference(PropertyReference<B, P> reference) {
        return parent.resolveReference(reference);
    }

    @Override
    public <T, D extends Deserializer<? extends T>> D findCustomDeserializer(Class<? extends D> deserializerClass) throws SerdeException {
        if (deserializerClass == OneRelationDeserializer.class) {
            OneRelationDeserializer oneRelationDeserializer = new OneRelationDeserializer() {

                @Override
                public Deserializer<Object> createSpecific(DecoderContext decoderContext, Argument<? super Object> type) throws SerdeException {
                    Deserializer<?> relationDeser = findDeserializer(type);
                    return new Deserializer<>() {
                        @Override
                        public Object deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) throws IOException {
                            Object deserialized = deserializeNullable(decoder, decoderContext, type);
                            if (deserialized == null) {
                                throw nullDeserializationException(type);
                            }
                            return deserialized;
                        }

                        @Override
                        @Nullable
                        public Object deserializeNullable(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) throws IOException {
                            if (decoder.decodeNull()) {
                                return null;
                            }
                            BsonDocument document = documentDecoder().deserialize(decoder, decoderContext, type);
                            if (document == null || document.size() <= 1) {
                                return null;
                            }
                            return relationDeser.deserialize(new BsonReaderDecoder(document.asBsonReader(), LimitingStream.DEFAULT_LIMITS), decoderContext, type);
                        }
                    };
                }

                @Override
                public Object deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) {
                    throw new IllegalStateException("Create specific call is required!");
                }
            };
            return (D) oneRelationDeserializer;
        }
        if (deserializerClass == IdDeserializer.class) {
            IdDeserializer idDeserializer = new IdDeserializer() {

                @Override
                public Deserializer<Object> createSpecific(DecoderContext decoderContext, Argument<? super Object> type) throws SerdeException {
                    if (type.getType().isAssignableFrom(String.class) && type.isAnnotationPresent(GeneratedValue.class)) {
                        return new Deserializer<>() {
                            @Override
                            public Object deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) throws IOException {
                                String decoded = decodeGeneratedStringId(decoder, decoderContext);
                                if (decoded == null) {
                                    throw nullDeserializationException(type);
                                }
                                return decoded;
                            }

                            @Override
                            @Nullable
                            public Object deserializeNullable(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) throws IOException {
                                if (decoder.decodeNull()) {
                                    return null;
                                }
                                return decodeGeneratedStringId(decoder, decoderContext);
                            }
                        };
                    }
                    Deserializer<? extends Object> deserializer = findDeserializer(type);
                    return (Deserializer<Object>) deserializer.createSpecific(decoderContext, type);
                }

                @Override
                public Object deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) {
                    throw new IllegalStateException("Create specific call is required!");
                }
            };
            return (D) idDeserializer;
        }
        if (deserializerClass == CustomConverterDeserializer.class) {
            CustomConverterDeserializer customConverterDeserializer = new CustomConverterDeserializer() {

                @Override
                public Deserializer<Object> createSpecific(DecoderContext decoderContext, Argument<? super Object> type) throws SerdeException {
                    Class<?> converterClass = type.getAnnotationMetadata().classValue(MappedProperty.class, "converter")
                            .orElseThrow(IllegalStateException::new);
                    Class<Object> converterPersistedType = type.getAnnotationMetadata().classValue(MappedProperty.class, "converterPersistedType")
                            .orElseThrow(IllegalStateException::new);
                    Argument<Object> convertedType = Argument.of(converterPersistedType);
                    AttributeConverter<Object, Object> converter = attributeConverterRegistry.getConverter(converterClass);
                    // specialize for the persisted type, which may be Object when the converter declares none
                    Deserializer<?> deserializer = findDeserializer(convertedType).createSpecific(decoderContext, convertedType);
                    return new Deserializer<>() {
                        @Override
                        public Object deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) throws IOException {
                            Object converted = deserializeNullable(decoder, decoderContext, type);
                            if (converted == null) {
                                throw nullDeserializationException(type);
                            }
                            return converted;
                        }

                        @Override
                        @Nullable
                        public Object deserializeNullable(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) throws IOException {
                            if (decoder.decodeNull()) {
                                return null;
                            }
                            Object deserialized = deserializer.deserializeNullable(decoder, decoderContext, convertedType);
                            return converter.convertToEntityValue(deserialized, ConversionContext.of(convertedType));
                        }
                    };
                }

                @Override
                public Object deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Object> type) {
                    throw new IllegalStateException("Create specific call is required!");
                }
            };
            return (D) customConverterDeserializer;
        }
        return parent.findCustomDeserializer(deserializerClass);
    }

    private CodecBsonDecoder<BsonDocument> documentDecoder() {
        CodecBsonDecoder<BsonDocument> decoder = documentDecoder;
        if (decoder == null) {
            decoder = new CodecBsonDecoder<>(new BsonDocumentCodec(codecRegistry));
            documentDecoder = decoder;
        }
        return decoder;
    }

    private CodecBsonDecoder<BsonValue> valueDecoder() {
        CodecBsonDecoder<BsonValue> decoder = valueDecoder;
        if (decoder == null) {
            decoder = new CodecBsonDecoder<>(codecRegistry.get(BsonValue.class));
            valueDecoder = decoder;
        }
        return decoder;
    }

    @Nullable
    private String decodeGeneratedStringId(Decoder decoder, Deserializer.DecoderContext decoderContext) throws IOException {
        if (decoder instanceof BsonReaderDecoder) {
            BsonValue value = valueDecoder().deserialize(decoder, decoderContext, BSON_VALUE);
            if (value == null || value.isNull()) {
                return null;
            }
            return switch (value.getBsonType()) {
                case OBJECT_ID -> value.asObjectId().getValue().toHexString();
                case STRING -> value.asString().getValue();
                default -> throw new SerdeException("Cannot decode BSON " + value.getBsonType() + " value as generated String id");
            };
        }
        return decoder.decodeStringNullable();
    }

    @Override
    public <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
        Codec<? extends T> codec = codecRegistry.get(type.getType(), codecRegistry);
        if (codec instanceof MappedCodec<? extends T> mappedCodec) {
            return mappedCodec.deserializer;
        }
        if (codec != null && CodecUtils.shouldUseCodec(codec)) {
            return new CodecBsonDecoder<>((Codec<T>) codec);
        }
        return parent.findDeserializer(type);
    }

    @Override
    public <D extends PropertyNamingStrategy> D findNamingStrategy(Class<? extends D> namingStrategyClass) throws SerdeException {
        if (namingStrategyClass == IdPropertyNamingStrategy.class) {
            return (D) DataSerdeRegistry.ID_PROPERTY_NAMING_STRATEGY;
        }
        return parent.findNamingStrategy(namingStrategyClass);
    }

    @Override
    public <T> Collection<BeanIntrospection<? extends T>> getDeserializableSubtypes(Class<T> superType) {
        return parent.getDeserializableSubtypes(superType);
    }

    @Override
    public <B, P> void pushManagedRef(PropertyReference<B, P> reference) {
        parent.pushManagedRef(reference);
    }

    @Override
    public void popManagedRef() {
        parent.popManagedRef();
    }

    @Override
    public Optional<DeserializationConfiguration> getDeserializationConfiguration() {
        return parent.getDeserializationConfiguration();
    }

    @Override
    public boolean hasView(Class<?>... views) {
        return this.mongoDataConfiguration.isIgnoreJsonViews() || parent.hasView(views);
    }

    private static SerdeException nullDeserializationException(Argument<?> type) {
        return new SerdeException("Deserializer returned null for non-null deserialization of " + type.getName());
    }

}
