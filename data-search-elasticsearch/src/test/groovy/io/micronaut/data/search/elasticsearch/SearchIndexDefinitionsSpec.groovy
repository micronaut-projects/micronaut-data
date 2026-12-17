package io.micronaut.data.search.elasticsearch

import io.micronaut.core.type.Argument
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.search.document.init.SearchIndexDefinitions
import io.micronaut.json.JsonMapper
import spock.lang.Specification

/**
 * The create-index body of an entity with {@code @SearchIndexSettings} and {@code @SearchMapping}.
 */
class SearchIndexDefinitionsSpec extends Specification {

    void "the declared settings and field mappings replace the generated ones"() {
        when:
        def body = SearchIndexDefinitions.mappingFor(new RuntimePersistentEntity<TunedBook>(TunedBook), null)

        then:
        body.contains('"settings":{"number_of_shards":2,"analysis":{"analyzer":{"folded":{"tokenizer":"standard","filter":["lowercase","asciifolding"]}}}}')
        // the keyword sub-field the derived equality, range and sort queries address is kept
        mappedFields(body).title == [type: "text", analyzer: "folded", fielddata: true, fields: [keyword: [type: "keyword", ignore_above: 8191]]]
        body.contains('"isbn":{"type":"keyword","ignore_above":64}')
        body.contains('"id":{"type":"keyword","ignore_above":8191}')
    }

    void "an autocomplete field keeps the keyword sub-field that exact matches and sorts use"() {
        when:
        def body = SearchIndexDefinitions.mappingFor(new RuntimePersistentEntity<io.micronaut.data.search.elasticsearch.memory.Recipe>(io.micronaut.data.search.elasticsearch.memory.Recipe), null)

        then:
        body.contains('"name":{"type":"search_as_you_type","analyzer":"standard","fields":{"keyword":{')
        body.contains('"cuisine":{"type":"keyword","ignore_above":8191}')
    }

    void "a declared mapping of an analysed field gets the keyword sub-field unless it declares one"() {
        when:
        def body = SearchIndexDefinitions.mappingFor(new RuntimePersistentEntity<KeywordMappedBook>(KeywordMappedBook), null)

        then: "a keyword sub-field is added next to the declared sub-fields"
        mappedFields(body).title == [type: "text", fields: [raw: [type: "keyword"], keyword: [type: "keyword", ignore_above: 8191]]]

        and: "a declared keyword sub-field is kept as it is"
        mappedFields(body).subtitle == [type: "text", fields: [keyword: [type: "keyword", ignore_above: 100]]]

        and: "a keyword search field has no sub-field, as it is matched itself"
        mappedFields(body).code == [type: "keyword", ignore_above: 64]
    }

    private static Map mappedFields(String body) {
        Map<String, Object> parsed = JsonMapper.createDefault().readValue(body, Argument.mapOf(String, Object))
        return ((Map<String, Object>) parsed.get("mappings")).get("properties") as Map
    }

    void "declared settings are merged into the store's defaults object by object"() {
        given:
        def transport = Stub(io.micronaut.data.search.document.runtime.SearchTransport) {
            indexSettings() >> [analysis: [filter: [shingles: [type: "shingle"]]]]
        }

        when:
        def body = SearchIndexDefinitions.mappingFor(new RuntimePersistentEntity<TunedBook>(TunedBook), transport)

        then:
        body.contains('"settings":{"analysis":{"filter":{"shingles":{"type":"shingle"}},"analyzer":{"folded":{"tokenizer":"standard","filter":["lowercase","asciifolding"]}}},"number_of_shards":2}')
    }

    void "a property can repeat @SearchField to combine text, keyword and autocomplete"() {
        given:
        def entity = new RuntimePersistentEntity<MultiMappedBook>(MultiMappedBook)

        when:
        def body = SearchIndexDefinitions.mappingFor(entity, null)
        def fields = mappedFields(body)

        then:
        fields.title == [type: "text", analyzer: "english", fields: [
            keyword: [type: "keyword", ignore_above: 8191],
            autocomplete: [type: "search_as_you_type", analyzer: "english"]
        ]]
        fields.code == [type: "text", analyzer: "english", fields: [keyword: [type: "keyword", ignore_above: 8191]]]
        io.micronaut.data.search.document.query.DocumentSearchQueryBuilder.isAnalysed(entity.getPropertyByName("title"))
        io.micronaut.data.search.document.query.DocumentSearchQueryBuilder.isAnalysed(entity.getPropertyByName("code"))
        fields.tags == [type: "keyword", ignore_above: 8191]
    }

    @io.micronaut.data.annotation.MappedEntity
    @io.micronaut.data.annotation.search.Searchable
    static class MultiMappedBook {
        @io.micronaut.data.annotation.Id
        String id
        @io.micronaut.data.annotation.search.SearchField(type = io.micronaut.data.annotation.search.SearchFieldType.TEXT)
        @io.micronaut.data.annotation.search.SearchField(type = io.micronaut.data.annotation.search.SearchFieldType.AUTOCOMPLETE)
        String title
        @io.micronaut.data.annotation.search.SearchField(type = io.micronaut.data.annotation.search.SearchFieldType.TEXT)
        @io.micronaut.data.annotation.search.SearchField(type = io.micronaut.data.annotation.search.SearchFieldType.KEYWORD)
        String code
        String[] tags
    }
}
