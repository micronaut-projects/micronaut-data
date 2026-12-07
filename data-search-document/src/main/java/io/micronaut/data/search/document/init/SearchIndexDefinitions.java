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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.data.annotation.search.SearchFieldType;
import io.micronaut.data.annotation.search.SearchIndexSettings;
import io.micronaut.data.annotation.search.SearchMapping;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.search.document.query.DocumentSearchAnalyzers;
import io.micronaut.data.search.document.query.DocumentSearchQueryBuilder;
import io.micronaut.data.search.document.query.SearchJson;
import io.micronaut.json.JsonMapper;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import io.micronaut.data.search.document.runtime.SearchTransport;
import io.micronaut.data.model.vector.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the index mapping of a searchable entity: {@code text} fields with the entity language as
 * analyzer and a {@code keyword} sub-field for exact matches and sorting, {@code keyword} fields for
 * {@link SearchFieldType#KEYWORD}, and {@code search_as_you_type} for {@link SearchFieldType#AUTOCOMPLETE}.
 * Every other property is mapped dynamically by the store.
 *
 * @since 5.3.0
 */
@Internal
public final class SearchIndexDefinitions {

    private static final String KEYWORD = "keyword";
    private static final String FIELDS = "fields";
    private static final String ANALYZER = "analyzer";
    private static final String TYPE = "type";
    // the longest value in characters whose UTF-8 bytes always fit the 32766-byte limit of a keyword term
    private static final int KEYWORD_IGNORE_ABOVE = 8191;
    private static final JsonMapper JSON_MAPPER = JsonMapper.createDefault();
    private static final Map<String, Object> KEYWORD_MAPPING = keywordMapping();
    private static final Map<String, Object> KEYWORD_SUB_FIELD = Map.of(KEYWORD, KEYWORD_MAPPING);

    private SearchIndexDefinitions() {
    }

    private static Map<String, Object> keywordMapping() {
        Map<String, Object> mapping = new LinkedHashMap<>(2);
        mapping.put(TYPE, KEYWORD);
        mapping.put("ignore_above", KEYWORD_IGNORE_ABOVE);
        return Collections.unmodifiableMap(mapping);
    }

    /**
     * @param entity The entity
     * @return The create-index request body JSON
     */
    public static String mappingFor(PersistentEntity entity) {
        return mappingFor(entity, null);
    }

    /**
     * The index body of an entity: the search field mappings, the vector field mappings and the index settings of
     * the store, with its vector settings for an entity with a vector property.
     *
     * @param entity The entity
     * @param transport The transport creating the index, for store-specific vector mappings and settings
     * @return The create-index body as JSON
     */
    public static String mappingFor(PersistentEntity entity, @Nullable SearchTransport transport) {
        String analyzer = analyzerFor(TextSearchSupport.resolveLanguage(entity));
        Map<String, Object> properties = new LinkedHashMap<>();
        if (transport != null) {
            addVectorMappings(entity, transport, properties);
        }
        for (PersistentProperty property : TextSearchSupport.searchFields(entity)) {
            Map<String, Object> declaredMapping = declaredMapping(property);
            properties.put(property.getName(), declaredMapping != null ? declaredMapping : searchFieldMapping(property, analyzer));
        }
        addOtherMappings(entity, properties);
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> settings = indexSettings(entity, transport);
        if (!settings.isEmpty()) {
            body.put("settings", settings);
        }
        body.put("mappings", Map.of("properties", properties));
        return SearchJson.write(body);
    }

    /**
     * The other string properties are compared exactly by the derived queries, so they are keywords rather than the
     * analyzed text a dynamic mapping would give them; the id is one of them, as the cursored pages sort on it as a
     * tiebreaker.
     */
    private static void addOtherMappings(PersistentEntity entity, Map<String, Object> properties) {
        List<PersistentProperty> others = new ArrayList<>(entity.getPersistentProperties());
        if (entity.getIdentity() != null) {
            others.add(entity.getIdentity());
        }
        for (PersistentProperty property : others) {
            Map<String, Object> declaredMapping = declaredMapping(property);
            String key = property.getName();
            if (declaredMapping != null) {
                properties.put(key, declaredMapping);
            } else if (!properties.containsKey(key)) {
                Map<String, Object> mapping = otherMapping(property);
                if (mapping != null) {
                    properties.put(key, mapping);
                }
            }
        }
    }

    private static Map<String, Object> indexSettings(PersistentEntity entity, @Nullable SearchTransport transport) {
        Map<String, Object> settings = new LinkedHashMap<>();
        if (transport != null) {
            settings.putAll(transport.indexSettings());
            if (hasVectors(entity)) {
                // the settings of vector search, such as the k-NN plugin of OpenSearch, which an index without
                // vectors does not need and a cluster without the plugin rejects
                deepMerge(settings, transport.vectorIndexSettings());
            }
        }
        entity.getAnnotationMetadata().stringValue(SearchIndexSettings.class)
            .filter(json -> !json.isBlank())
            .ifPresent(json -> deepMerge(settings, readJson(json, "@SearchIndexSettings of " + entity.getName())));
        return settings;
    }

    /**
     * @param property A property
     * @return Its {@code @SearchMapping} JSON as a map, or {@code null} when it declares none
     */
    @Nullable
    private static Map<String, Object> declaredMapping(PersistentProperty property) {
        return property.getAnnotationMetadata().stringValue(SearchMapping.class)
            .filter(json -> !json.isBlank())
            .map(json -> withKeywordSubField(property, readJson(json, "@SearchMapping of " + property.getName())))
            .orElse(null);
    }

    /**
     * Adds the {@code keyword} sub-field to the declared mapping of an analysed search field, unless it declares
     * one, as the derived equality, range and sort queries address {@code <field>.keyword}.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withKeywordSubField(PersistentProperty property, Map<String, Object> mapping) {
        if (!DocumentSearchQueryBuilder.isAnalysed(property)) {
            return mapping;
        }
        Map<String, Object> fields = mapping.get(FIELDS) instanceof Map<?, ?> declared
            ? new LinkedHashMap<>((Map<String, Object>) declared)
            : new LinkedHashMap<>();
        if (fields.containsKey(KEYWORD)) {
            return mapping;
        }
        fields.putAll(KEYWORD_SUB_FIELD);
        Map<String, Object> merged = new LinkedHashMap<>(mapping);
        merged.put(FIELDS, fields);
        return merged;
    }

    /**
     * Merges the declared settings into the store's defaults: nested objects are merged key by key, so
     * declaring {@code "index": {...}} keeps the defaults under {@code index} it does not name.
     */
    @SuppressWarnings("unchecked")
    private static void deepMerge(Map<String, Object> target, Map<String, Object> source) {
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry.getValue() instanceof Map<?, ?> nested && target.get(entry.getKey()) instanceof Map<?, ?> existing) {
                Map<String, Object> merged = new LinkedHashMap<>((Map<String, Object>) existing);
                deepMerge(merged, (Map<String, Object>) nested);
                target.put(entry.getKey(), merged);
            } else {
                target.put(entry.getKey(), entry.getValue());
            }
        }
    }

    private static Map<String, Object> readJson(String json, String what) {
        try {
            Map<String, Object> map = JSON_MAPPER.readValue(json, Argument.mapOf(String.class, Object.class));
            return map == null ? Map.of() : map;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot parse the " + what + ": " + e.getMessage(), e);
        }
    }

    /**
     * The dimension of a vector property, declared with {@code @Column(length)}.
     *
     * @param property The property
     * @return The dimension, or {@code -1}
     */
    public static int vectorDimensions(PersistentProperty property) {
        return property.getAnnotationMetadata().intValue("jakarta.persistence.Column", "length").orElse(-1);
    }

    private static boolean hasVectors(PersistentEntity entity) {
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property.isAssignable(Vector.class)) {
                return true;
            }
        }
        return false;
    }

    private static void addVectorMappings(PersistentEntity entity, SearchTransport transport, Map<String, Object> properties) {
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property.isAssignable(Vector.class)) {
                Map<String, Object> mapping = transport.vectorFieldMapping(vectorDimensions(property));
                if (mapping != null) {
                    properties.put(property.getName(), mapping);
                }
            }
        }
    }

    /** The mapping of a {@code @SearchField}: keyword, search-as-you-type or analysed text with a keyword sub-field. */
    private static Map<String, Object> searchFieldMapping(PersistentProperty property, String analyzer) {
        List<SearchFieldType> types = TextSearchSupport.searchFieldTypes(property.getAnnotationMetadata());
        String declaredAnalyzer = TextSearchSupport.searchFieldAnalyzer(property.getAnnotationMetadata());
        String effectiveAnalyzer = declaredAnalyzer != null ? declaredAnalyzer : analyzer;
        boolean hasText = types.contains(SearchFieldType.TEXT) || types.isEmpty();
        boolean hasAutocomplete = types.contains(SearchFieldType.AUTOCOMPLETE);
        if (!hasText && !hasAutocomplete) {
            return KEYWORD_MAPPING;
        }
        Map<String, Object> field = new LinkedHashMap<>();
        field.put(TYPE, hasText ? "text" : "search_as_you_type");
        field.put(ANALYZER, effectiveAnalyzer);
        if (hasText && hasAutocomplete) {
            Map<String, Object> subFields = new LinkedHashMap<>(KEYWORD_SUB_FIELD);
            Map<String, Object> autocomplete = new LinkedHashMap<>();
            autocomplete.put(TYPE, "search_as_you_type");
            autocomplete.put(ANALYZER, effectiveAnalyzer);
            subFields.put("autocomplete", autocomplete);
            field.put(FIELDS, subFields);
        } else {
            // exact matches and sorts use the keyword sub-field
            field.put(FIELDS, KEYWORD_SUB_FIELD);
        }
        return field;
    }

    /**
     * The mapping of a property that is not searched: a keyword for a string-like value, and the keyword
     * mappings of an embedded object's properties, so exact matches and sorts work on them too.
     */
    @Nullable
    private static Map<String, Object> otherMapping(PersistentProperty property) {
        if (property instanceof Embedded embedded) {
            Map<String, Object> nested = new LinkedHashMap<>();
            for (PersistentProperty embeddedProperty : embedded.getAssociatedEntity().getPersistentProperties()) {
                Map<String, Object> mapping = otherMapping(embeddedProperty);
                if (mapping != null) {
                    nested.put(embeddedProperty.getName(), mapping);
                }
            }
            return nested.isEmpty() ? null : Map.of("properties", nested);
        }
        return !(property instanceof Association) && isKeyword(property) ? KEYWORD_MAPPING : null;
    }

    private static boolean isKeyword(PersistentProperty property) {
        DataType dataType = property.getDataType();
        return dataType == DataType.STRING || dataType == DataType.STRING_ARRAY || dataType == DataType.UUID || dataType == DataType.CHARACTER || property.isEnum();
    }

    /**
     * Maps a language name to the built-in language analyzer of the store.
     *
     * @param language The language
     * @return The analyzer name
     */
    public static String analyzerFor(String language) {
        return DocumentSearchAnalyzers.analyzerFor(language);
    }
}
