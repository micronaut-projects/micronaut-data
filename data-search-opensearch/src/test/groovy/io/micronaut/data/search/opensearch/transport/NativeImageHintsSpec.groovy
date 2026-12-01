package io.micronaut.data.search.opensearch.transport

import io.micronaut.core.annotation.TypeHint
import io.micronaut.core.graal.GraalReflectionConfigurer
import org.opensearch.client.opensearch._types.query_dsl.Query
import org.opensearch.client.opensearch.core.SearchRequest
import org.opensearch.client.opensearch.indices.IndexSettings
import spock.lang.Specification

/**
 * The OpenSearch client reads the static {@code _DESERIALIZER} field of each type the transport parses a body into
 * by reflection, so those types are registered for the native image, as for Elasticsearch.
 */
class NativeImageHintsSpec extends Specification {

    void "the types the transport deserializes by reflection have their public fields registered"() {
        given:
        def configurer = Class.forName('io.micronaut.data.search.opensearch.transport.$OpenSearchSearchTransport$ReflectConfig')
            .getDeclaredConstructor().newInstance() as GraalReflectionConfigurer

        expect:
        def configured = configurer.annotationMetadata.getAnnotationValuesByName("io.micronaut.core.annotation.ReflectionConfig")
        configured.collect { it.classValue("type").get() }.containsAll([SearchRequest, Query, IndexSettings])
        configured.every { it.stringValues("accessType") as List == [TypeHint.AccessType.ALL_PUBLIC_FIELDS.name()] }
    }
}
