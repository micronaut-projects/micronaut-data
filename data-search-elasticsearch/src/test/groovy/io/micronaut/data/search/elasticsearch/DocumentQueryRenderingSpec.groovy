package io.micronaut.data.search.elasticsearch

import io.micronaut.annotation.processing.test.AbstractTypeElementSpec
import io.micronaut.data.annotation.Query
import io.micronaut.data.intercept.annotation.DataMethod
import io.micronaut.data.intercept.annotation.DataMethodQuery
import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.search.document.convert.SimpleQueryStringConverter
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import io.micronaut.inject.writer.BeanDefinitionVisitor

/**
 * The query bodies of numeric ids, ids compared ignoring case, case-folded comparisons of two properties
 * and unsupported selections.
 */
class DocumentQueryRenderingSpec extends AbstractTypeElementSpec {

    private static final String SOURCE = """
package test;

import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.repository.CrudRepository;
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository;
import java.util.List;

@MappedEntity("ledgers")
@Searchable
class Ledger {
    @Id
    private Long id;
    @SearchField
    private String title;
    private String author;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getAuthor() { return author; }
    public void setAuthor(String author) { this.author = author; }
}

@MappedEntity("codes")
class Code {
    @Id
    private String id;
    private String label;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
}

@io.micronaut.core.annotation.Introspected
record LedgerView(String title) {
}

@ElasticsearchRepository
interface LedgerRepository extends CrudRepository<Ledger, Long> {
    @jakarta.data.repository.Query("WHERE id = 42")
    List<Ledger> theAnswer();
    List<Ledger> findByIdInList(List<Long> ids);
    @jakarta.data.repository.Query("WHERE LOWER(title) = LOWER(author)")
    List<Ledger> sameTitleAndAuthorIgnoringCase();
    @jakarta.data.repository.Query("WHERE NOT (LOWER(title) < author)")
    List<Ledger> lowerTitleNotBeforeAuthor();
    List<String> findTitleByAuthor(String author);
    List<LedgerView> findByAuthor(String author);
}

@ElasticsearchRepository
interface CodeRepository extends io.micronaut.data.repository.GenericRepository<Code, String> {
    List<Code> findByIdIgnoreCase(String id);
    List<Code> findById(String id);
}
"""

    private BeanDefinition<?> repository(String name) {
        buildBeanDefinition('test.' + name + BeanDefinitionVisitor.PROXY_SUFFIX, SOURCE)
    }

    private static jakarta.json.JsonObject json(String text) {
        jakarta.json.Json.createReader(new StringReader(text)).withCloseable { it.readObject() }
    }

    private static String query(ExecutableMethod<?, ?> method) {
        // a Jakarta Data query keeps its text as the @Query value and its rendering in the queries of @DataMethod,
        // a finder renders into the @Query value
        def rendered = method.getAnnotation(DataMethod).getAnnotations(DataMethod.META_MEMBER_QUERIES, DataMethodQuery)
        rendered.isEmpty() ? method.getAnnotation(Query).stringValue().orElse(null) : rendered.first().stringValue().orElse(null)
    }

    void "the ids query takes numeric ids as strings"() {
        given:
        def ledgers = repository("LedgerRepository")

        expect: "a literal is written as a string, a bound id is converted when it is bound"
        json(query(ledgers.getRequiredMethod("theAnswer"))) == json('{"query":{"ids":{"values":["42"]}}}')
        json(query(ledgers.getRequiredMethod("findByIdInList", List))) == json('{"query":{"ids":{"values":[{"$mn_qp":0,"$mn_wildcard":"id"}]}}}')
    }

    void "an id compared ignoring case is a case-insensitive term on the id keyword, not an ids query"() {
        given:
        def codes = repository("CodeRepository")

        expect:
        json(query(codes.getRequiredMethod("findByIdIgnoreCase", String))) == json('{"query":{"term":{"id":{"value":{"$mn_qp":0},"case_insensitive":true}}}}')
        json(query(codes.getRequiredMethod("findById", String))) == json('{"query":{"ids":{"values":[{"$mn_qp":0,"$mn_wildcard":"id"}]}}}')
    }

    void "the case-folded forms of two properties compare in a script"() {
        given:
        def ledgers = repository("LedgerRepository")

        expect:
        query(ledgers.getRequiredMethod("sameTitleAndAuthorIgnoringCase")).contains(
                "if (doc['title.keyword'].size() == 0 || doc['author'].size() == 0) { return false; } return doc['title.keyword'].value.toLowerCase(Locale.ROOT).compareTo(doc['author'].value.toLowerCase(Locale.ROOT)) == 0;")
        query(ledgers.getRequiredMethod("lowerTitleNotBeforeAuthor")).contains(
                "return doc['title.keyword'].value.toLowerCase(Locale.ROOT).compareTo(doc['author'].value) >= 0;")
    }

    void "an attribute selection and a DTO projection are marked with their selected paths"() {
        given:
        def ledgers = repository("LedgerRepository")

        expect:
        query(ledgers.getRequiredMethod("findTitleByAuthor", String)).contains('"$mn_projection":"title"')
        !query(ledgers.getRequiredMethod("findTitleByAuthor", String)).contains('$mn_unsupported')
        query(ledgers.getRequiredMethod("findByAuthor", String)).contains('"$mn_projection":["title"]')
        !query(ledgers.getRequiredMethod("findByAuthor", String)).contains('$mn_unsupported')
    }

    void "a prefix phrase with repeated spaces has no match-all word"() {
        expect:
        SimpleQueryStringConverter.render('"micronaut  da', MatchMode.PREFIX) == "(micronaut* da*)"
        SimpleQueryStringConverter.render('kotlin -" micronaut   da "', MatchMode.PREFIX) == "kotlin* -(micronaut* da*)"
    }
}
