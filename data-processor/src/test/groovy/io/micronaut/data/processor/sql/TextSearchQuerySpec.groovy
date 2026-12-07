package io.micronaut.data.processor.sql

import io.micronaut.core.async.annotation.SingleResult
import io.micronaut.data.intercept.annotation.DataMethod
import io.micronaut.data.annotation.search.HybridSearchMethod
import io.micronaut.data.intercept.annotation.DataMethodQuery
import io.micronaut.data.intercept.annotation.DataMethodQueryParameter
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.data.model.runtime.convert.OracleTextQueryConverter
import io.micronaut.data.model.runtime.convert.PostgresTsQueryConverter
import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.vector.search.Score
import io.micronaut.data.processor.visitors.AbstractDataSpec
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import spock.lang.Unroll

import static io.micronaut.data.processor.visitors.TestUtils.getQuery

class TextSearchQuerySpec extends AbstractDataSpec {

    private static final String ENTITY = """
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.SearchWeight;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable
class Article {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField(weight = SearchWeight.HIGH)
    private String title;
    @SearchField(weight = SearchWeight.LOWEST)
    private String body;
    private String author;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public String getAuthor() { return author; }
    public void setAuthor(String author) { this.author = author; }
}
"""

    private BeanDefinition<?> articleRepository(String methods, String dialect = "POSTGRES") {
        buildRepository('test.ArticleRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.repository.SearchRepository;
${ENTITY}
@JdbcRepository(dialect = Dialect.${dialect})
interface ArticleRepository extends CrudRepository<Article, Long>, SearchRepository<Article, Long> {
${methods}
}
""")
    }

    private static List<String> converters(ExecutableMethod<?, ?> method) {
        method.getAnnotation(DataMethod).getAnnotations(DataMethod.META_MEMBER_PARAMETERS, DataMethodQueryParameter)
                .collect { it.stringValue(DataMethodQueryParameter.META_MEMBER_CONVERTER).orElse(null) }
    }

    void "find by a property search keyword renders a tsvector match without a score"() {
        given:
        def repository = articleRepository("""
    List<Article> findByTitleSearch(String q);
""")
        def method = repository.getRequiredMethod("findByTitleSearch", String)

        expect:
        getQuery(method) == 'SELECT article_."id",article_."title",article_."body",article_."author" FROM "article" article_ WHERE (setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') @@ to_tsquery(\'english\',?))'
        converters(method) == [PostgresTsQueryConverter.Any.name]
    }

    @Unroll
    void "search keyword #keyword renders mode #converter"() {
        given:
        def repository = articleRepository("""
    List<Article> findByAuthor${keyword}(String q);
""")
        def method = repository.getRequiredMethod("findByAuthor${keyword}", String)

        expect:
        getQuery(method) == "SELECT article_.\"id\",article_.\"title\",article_.\"body\",article_.\"author\" FROM \"article\" article_ WHERE (to_tsvector('english',coalesce(article_.\"author\",'')) @@ to_tsquery('english',?))"
        converters(method) == [converter]

        where:
        keyword          | converter
        "Search"         | PostgresTsQueryConverter.Any.name
        "SearchAll"      | PostgresTsQueryConverter.All.name
        "SearchPhrase"   | PostgresTsQueryConverter.Phrase.name
        "SearchPrefix"   | PostgresTsQueryConverter.Prefix.name
    }

    void "search prefix with SearchResults projects and orders by the score"() {
        given:
        def repository = articleRepository("""
    SearchResults<Article> searchByTitleSearchAll(String q);
""")
        def method = repository.getRequiredMethod("searchByTitleSearchAll", String)
        def query = getQuery(method)

        expect:
        query == 'SELECT article_."id",article_."title",article_."body",article_."author",ts_rank_cd(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\'),to_tsquery(\'english\',?)) AS mn_score FROM "article" article_ WHERE (setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') @@ to_tsquery(\'english\',?)) ORDER BY ts_rank_cd(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\'),to_tsquery(\'english\',?)) DESC'
        converters(method) == [PostgresTsQueryConverter.All.name] * 3
    }

    void "SearchRepository search covers every search field with its weight"() {
        given:
        def repository = articleRepository("")
        def search = repository.getRequiredMethod("search", String)
        def countHits = repository.getRequiredMethod("countHits", String)

        expect:
        getQuery(search) == 'SELECT article_."id",article_."title",article_."body",article_."author",ts_rank_cd(ts_delete(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') || \'\'\'mn_gap\'\':100\'::tsvector || setweight(to_tsvector(\'english\',coalesce(article_."body",\'\')),\'D\'),\'mn_gap\'),to_tsquery(\'english\',?)) AS mn_score FROM "article" article_ WHERE (ts_delete(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') || \'\'\'mn_gap\'\':100\'::tsvector || setweight(to_tsvector(\'english\',coalesce(article_."body",\'\')),\'D\'),\'mn_gap\') @@ to_tsquery(\'english\',?)) ORDER BY ts_rank_cd(ts_delete(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') || \'\'\'mn_gap\'\':100\'::tsvector || setweight(to_tsvector(\'english\',coalesce(article_."body",\'\')),\'D\'),\'mn_gap\'),to_tsquery(\'english\',?)) DESC'
        getQuery(countHits) == 'SELECT COUNT(*) FROM "article" article_ WHERE (ts_delete(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') || \'\'\'mn_gap\'\':100\'::tsvector || setweight(to_tsvector(\'english\',coalesce(article_."body",\'\')),\'D\'),\'mn_gap\') @@ to_tsquery(\'english\',?))'
        converters(countHits) == [PostgresTsQueryConverter.Any.name]
    }

    void "SearchRepository search with a pageable orders by the score unless the pageable is sorted"() {
        given:
        def repository = articleRepository("""
    SearchResults<Article> searchByTitleSearch(String q, Sort sort);
    SearchResults<Article> searchByTitleSearchAll(String q, Pageable pageable);
    List<Article> findByTitleSearch(String q, Pageable pageable);
""")
        def search = repository.getRequiredMethod("search", String, Pageable)
        def sorted = repository.getRequiredMethod("searchByTitleSearch", String, Sort)
        def paged = repository.getRequiredMethod("searchByTitleSearchAll", String, Pageable)

        expect: 'the query leaves the order to the runtime, which falls back to the score for an unsorted pageable or sort'
        !getQuery(search).contains("ORDER BY")
        getQuery(search).contains(" AS mn_score FROM ")
        search.getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
        !getQuery(sorted).contains("ORDER BY")
        sorted.getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
        paged.getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)

        and: 'a query that orders itself, or has no score, is not marked'
        !repository.getRequiredMethod("search", String).getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
        !repository.getRequiredMethod("findByTitleSearch", String, Pageable).getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
    }

    void "a property whose name ends in Search keeps its equality meaning"() {
        given:
        def repository = buildRepository('test.QueryRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@MappedEntity
class SavedQuery {
    @Id
    @GeneratedValue
    private Long id;
    private String savedSearch;
    private String search;
    private String searchAll;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSavedSearch() { return savedSearch; }
    public void setSavedSearch(String savedSearch) { this.savedSearch = savedSearch; }
    public String getSearch() { return search; }
    public void setSearch(String search) { this.search = search; }
    public String getSearchAll() { return searchAll; }
    public void setSearchAll(String searchAll) { this.searchAll = searchAll; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface QueryRepository extends CrudRepository<SavedQuery, Long> {
    List<SavedQuery> findBySavedSearch(String savedSearch);
    List<SavedQuery> findBySearch(String search);
    List<SavedQuery> findBySearchAll(String searchAll);
    long countBySavedSearchAndSearch(String savedSearch, String search);
}
""")

        expect:
        getQuery(repository.getRequiredMethod("findBySavedSearch", String)) == 'SELECT saved_query_."id",saved_query_."saved_search",saved_query_."search",saved_query_."search_all" FROM "saved_query" saved_query_ WHERE (saved_query_."saved_search" = ?)'
        getQuery(repository.getRequiredMethod("findBySearch", String)).endsWith('WHERE (saved_query_."search" = ?)')
        getQuery(repository.getRequiredMethod("findBySearchAll", String)).endsWith('WHERE (saved_query_."search_all" = ?)')
        getQuery(repository.getRequiredMethod("countBySavedSearchAndSearch", String, String)).endsWith('WHERE (saved_query_."saved_search" = ? AND saved_query_."search" = ?)')
    }

    void "the search keyword applies when the property before it exists, also next to a property ending in Search"() {
        given:
        def repository = buildRepository('test.NoteRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.search.SearchResults;

@MappedEntity
@Searchable
class Note {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String text;
    private String textSearch;
    private String savedSearch;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getTextSearch() { return textSearch; }
    public void setTextSearch(String textSearch) { this.textSearch = textSearch; }
    public String getSavedSearch() { return savedSearch; }
    public void setSavedSearch(String savedSearch) { this.savedSearch = savedSearch; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NoteRepository extends CrudRepository<Note, Long> {
    List<Note> findByTextSearch(String q);
    SearchResults<Note> searchBySavedSearchAndTextSearchAll(String savedSearch, String q);
}
""")
        def scored = repository.getRequiredMethod("searchBySavedSearchAndTextSearchAll", String, String)

        expect: 'an existing property before the keyword still makes it a text search'
        getQuery(repository.getRequiredMethod("findByTextSearch", String)).endsWith("WHERE (to_tsvector('english',coalesce(note_.\"text\",'')) @@ to_tsquery('english',?))")
        getQuery(scored).endsWith("WHERE (note_.\"saved_search\" = ? AND to_tsvector('english',coalesce(note_.\"text\",'')) @@ to_tsquery('english',?)) ORDER BY ts_rank_cd(to_tsvector('english',coalesce(note_.\"text\",'')),to_tsquery('english',?)) DESC")
        converters(scored) == [PostgresTsQueryConverter.All.name, null, PostgresTsQueryConverter.All.name, PostgresTsQueryConverter.All.name]
    }

    void "a SearchResults finder scores by its first search predicate that is not negated"() {
        given:
        def repository = articleRepository("""
    SearchResults<Article> searchByTitleNotSearchAndBodySearchAll(String excluded, String q);
    List<Article> findByTitleNotSearch(String q);
""")
        def method = repository.getRequiredMethod("searchByTitleNotSearchAndBodySearchAll", String, String)

        expect:
        getQuery(method).endsWith("WHERE (NOT(setweight(to_tsvector('english',coalesce(article_.\"title\",'')),'A') @@ to_tsquery('english',?)) AND setweight(to_tsvector('english',coalesce(article_.\"body\",'')),'D') @@ to_tsquery('english',?)) ORDER BY ts_rank_cd(setweight(to_tsvector('english',coalesce(article_.\"body\",'')),'D'),to_tsquery('english',?)) DESC")
        getQuery(repository.getRequiredMethod("findByTitleNotSearch", String)).contains("NOT(")
    }

    void "a SearchResults finder whose only search predicate is negated is rejected with a clear message"() {
        when:
        articleRepository("""
    SearchResults<Article> searchByTitleNotSearch(String q);
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A SearchResults finder cannot score its results by a negated search predicate")
    }

    @Unroll
    void "@SearchField on #description is rejected at compile time"() {
        when:
        buildRepository('test.PostRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
${searchable ? '@Searchable' : ''}
class Post {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private ${type} value;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ${type} getValue() { return value; }
    public void setValue(${type} value) { this.value = value; }
}

@MappedEntity
class Author {
    @Id
    @GeneratedValue
    private Long id;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PostRepository extends CrudRepository<Post, Long> {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains(message)

        where:
        description                    | type      | searchable | message
        "a number"                     | "Integer" | true       | "@SearchField property [value] of [test.Post] must be a text property, such as a String"
        "an association"               | "Author"  | true       | "@SearchField property [value] of [test.Post] must be a text property, such as a String"
        "an entity without @Searchable" | "String"  | false      | "@SearchField property [value] of [test.Post] is never searched: annotate the entity with @Searchable"
    }

    @Unroll
    void "#annotation JSON that is not one JSON object fails the compilation: #description"() {
        when:
        buildRepository('test.PostRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.SearchIndexSettings;
import io.micronaut.data.annotation.search.SearchMapping;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable
${annotation == 'SearchIndexSettings' ? "@SearchIndexSettings(\"${json}\")" : ''}
class Post {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    ${annotation == 'SearchMapping' ? "@SearchMapping(\"${json}\")" : ''}
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PostRepository extends CrudRepository<Post, Long> {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains(message)

        where:
        annotation            | description             | json                                       | message
        'SearchIndexSettings' | "a trailing comma"      | '{\\"number_of_shards\\": 2,}'             | "The @SearchIndexSettings of [test.Post] must be one JSON object: expected '\"' but found '}' at offset 23"
        'SearchIndexSettings' | "an array"              | '[1]'                                      | "The @SearchIndexSettings of [test.Post] must be one JSON object: expected '{' but found '[' at offset 0"
        'SearchMapping'       | "an unquoted key"       | '{type: \\"text\\"}'                          | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: expected '\"' but found 't' at offset 1"
        'SearchMapping'       | "content after it"      | '{\\"type\\": \\"text\\"} x'                    | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: unexpected character 'x' at offset 17"
        'SearchMapping'       | "an unclosed object"    | '{\\"fields\\": {\\"raw\\": true}'               | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: expected '}' but the JSON ends at offset 24"
        'SearchMapping'       | "an invalid escape"     | '{\\"a\\": \\"\\\\x\\"}'                    | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: invalid escape '\\x' at offset 9"
        'SearchMapping'       | "an unknown literal"    | '{\\"ok\\": tru}'                          | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: unexpected character 't' at offset 7"
        'SearchMapping'       | "a sign without digits" | '{\\"n\\": -}'                             | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: unexpected character '}' at offset 7"
        'SearchMapping'       | "a raw tab in a string" | '{\\"a\\": \\"x\ty\\"}'                     | "The @SearchMapping of property [title] of [test.Post] must be one JSON object: unescaped control character in a string at offset 9"
    }

    void "valid #annotation JSON compiles"() {
        when:
        def repository = buildRepository('test.PostRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.SearchIndexSettings;
import io.micronaut.data.annotation.search.SearchMapping;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable
@SearchIndexSettings("{\\"number_of_shards\\": 2, \\"analysis\\": {\\"filter\\": [\\"lowercase\\"], \\"n\\": -1.5e+3, \\"ok\\": true, \\"none\\": null, \\"s\\": \\"a\\\\u00e9\\\\n\\"}}")
class Post {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    @SearchMapping(" {\\"type\\": \\"text\\", \\"fields\\": {}} ")
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PostRepository extends CrudRepository<Post, Long> {
}
""")

        then:
        repository != null
    }

    void "no-property Search keyword and other predicates combine"() {
        given:
        def repository = articleRepository("""
    List<Article> findBySearchAndAuthor(String q, String author);
    long countBySearchAll(String q);
""")

        expect:
        getQuery(repository.getRequiredMethod("findBySearchAndAuthor", String, String)) == 'SELECT article_."id",article_."title",article_."body",article_."author" FROM "article" article_ WHERE (ts_delete(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') || \'\'\'mn_gap\'\':100\'::tsvector || setweight(to_tsvector(\'english\',coalesce(article_."body",\'\')),\'D\'),\'mn_gap\') @@ to_tsquery(\'english\',?) AND article_."author" = ?)'
        getQuery(repository.getRequiredMethod("countBySearchAll", String)) == 'SELECT COUNT(*) FROM "article" article_ WHERE (ts_delete(setweight(to_tsvector(\'english\',coalesce(article_."title",\'\')),\'A\') || \'\'\'mn_gap\'\':100\'::tsvector || setweight(to_tsvector(\'english\',coalesce(article_."body",\'\')),\'D\'),\'mn_gap\') @@ to_tsquery(\'english\',?))'
    }

    void "the entity language #language picks the text search configuration"() {
        given:
        def repository = buildRepository('test.NoteRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable(language = "${language}")
class Note {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String text;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NoteRepository extends CrudRepository<Note, Long> {
    List<Note> findByTextSearch(String q);
}
""")

        expect:
        getQuery(repository.getRequiredMethod("findByTextSearch", String)) == 'SELECT note_."id",note_."text" FROM "note" note_ WHERE (to_tsvector(\'' + language + '\',coalesce(note_."text",\'\')) @@ to_tsquery(\'' + language + '\',?))'

        where:
        language << ["german", "pg_catalog.english"]
    }

    void "a language that is not a configuration name is rejected at compile time"() {
        when:
        buildRepository('test.NoteRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable(language = "english') OR 1=1 --")
class Note {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String text;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NoteRepository extends CrudRepository<Note, Long> {
    List<Note> findByTextSearch(String q);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A search language must be a text search configuration name")
    }

    void "fuzzy search renders pg_trgm word similarity on PostgreSQL"() {
        given:
        def repository = articleRepository("""
    List<Article> findByTitleSearchFuzzy(String q);
    SearchResults<Article> searchBySearchFuzzy(String q);
""")
        def finder = repository.getRequiredMethod("findByTitleSearchFuzzy", String)
        def search = repository.getRequiredMethod("searchBySearchFuzzy", String)

        expect:
        getQuery(finder) == 'SELECT article_."id",article_."title",article_."body",article_."author" FROM "article" article_ WHERE (((article_."title" %> ANY (string_to_array(?,\' \'))) AND NOT EXISTS (SELECT 1 FROM unnest(string_to_array(?,\' \')) AS mn_term(t) WHERE mn_term.t <% article_."title")))'
        converters(finder) == [PostgresTsQueryConverter.FuzzyPositive.name, PostgresTsQueryConverter.FuzzyNegated.name]
        getQuery(search).startsWith('SELECT article_."id",article_."title",article_."body",article_."author",(SELECT coalesce(max(greatest(word_similarity(mn_term.t,article_."title") * 10,word_similarity(mn_term.t,article_."body") * 1)),0) FROM unnest(string_to_array(?,\' \')) AS mn_term(t)) AS mn_score FROM "article" article_ WHERE (((article_."title" %> ANY (string_to_array(?,\' \')) OR article_."body" %> ANY (string_to_array(?,\' \'))) AND NOT EXISTS')
        PostgresTsQueryConverter.renderFuzzy('kotln "fast rats" -cake OR tea -cake', false) == "kotln fast rats tea"
        PostgresTsQueryConverter.renderFuzzy('kotln "fast rats" -cake OR tea -cake', true) == "cake"
    }

    void "search is rejected on a dialect without text search"() {
        when:
        buildRepository('test.ArticleRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
${ENTITY}
@JdbcRepository(dialect = Dialect.H2)
interface ArticleRepository extends CrudRepository<Article, Long> {
    List<Article> findByTitleSearch(String q);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Unsupported") || e.message.contains("Full-text search is not supported by dialect: H2")
    }

    void "a search(String) method that does not return SearchResults names the expected type"() {
        when:
        buildRepository('test.ArticleRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
${ENTITY}
@JdbcRepository(dialect = Dialect.POSTGRES)
interface ArticleRepository extends CrudRepository<Article, Long> {
    List<Article> search(String q);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A search(String) method must return SearchResults<Article>")
    }

    void "an entity without search fields cannot be searched"() {
        when:
        buildRepository('test.PlainRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.repository.SearchRepository;

@MappedEntity
class Plain {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PlainRepository extends CrudRepository<Plain, Long>, SearchRepository<Plain, Long> {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("declares no @SearchField properties")
    }

    void "Oracle renders CONTAINS with a label per field and SCORE"() {
        given:
        def repository = articleRepository("""
    List<Article> findByTitleSearch(String q);
    List<Article> findByTitleSearchFuzzy(String q);
    SearchResults<Article> searchByTitleSearchPrefix(String q);
""", "ORACLE")

        expect:
        getQuery(repository.getRequiredMethod("findByTitleSearch", String)) == 'SELECT article_."ID",article_."TITLE",article_."BODY",article_."AUTHOR" FROM "ARTICLE" article_ WHERE (CONTAINS(article_."TITLE",?,1) > 0)'
        converters(repository.getRequiredMethod("findByTitleSearch", String)) == [OracleTextQueryConverter.Any.name]
        converters(repository.getRequiredMethod("findByTitleSearchFuzzy", String)) == [OracleTextQueryConverter.Fuzzy.name]
        getQuery(repository.getRequiredMethod("searchByTitleSearchPrefix", String)) == 'SELECT article_."ID",article_."TITLE",article_."BODY",article_."AUTHOR",SCORE(1) AS mn_score FROM "ARTICLE" article_ WHERE (CONTAINS(article_."TITLE",?,1) > 0) ORDER BY SCORE(1) DESC'
        converters(repository.getRequiredMethod("searchByTitleSearchPrefix", String)) == [OracleTextQueryConverter.Prefix.name]
    }

    void "Oracle gives each text match in a statement its own CONTAINS labels"() {
        given:
        def repository = articleRepository("""
    List<Article> findByTitleSearchAndBodySearch(String title, String body);
    SearchResults<Article> searchByTitleSearchAndAuthor(String title, String author);
""", "ORACLE")

        expect:
        getQuery(repository.getRequiredMethod("findByTitleSearchAndBodySearch", String, String)).contains('(CONTAINS(article_."TITLE",?,1) > 0 AND CONTAINS(article_."BODY",?,2) > 0)')
        getQuery(repository.getRequiredMethod("searchByTitleSearchAndAuthor", String, String)).contains('SCORE(1) AS mn_score')
        getQuery(repository.getRequiredMethod("searchByTitleSearchAndAuthor", String, String)).contains('CONTAINS(article_."TITLE",?,1) > 0')
    }

    void "Oracle searches several fields with positive and negated term sets"() {
        given:
        def repository = articleRepository("", "ORACLE")
        def search = repository.getRequiredMethod("search", String)
        def countHits = repository.getRequiredMethod("countHits", String)

        expect:
        getQuery(search) == 'SELECT article_."ID",article_."TITLE",article_."BODY",article_."AUTHOR",(SCORE(1) * 10 + SCORE(2) * 1) AS mn_score FROM "ARTICLE" article_ WHERE (((CONTAINS(article_."TITLE",?,1) > 0 OR CONTAINS(article_."BODY",?,2) > 0) AND NOT (CONTAINS(article_."TITLE",?,3) > 0 OR CONTAINS(article_."BODY",?,4) > 0))) ORDER BY (SCORE(1) * 10 + SCORE(2) * 1) DESC'
        converters(search) == [OracleTextQueryConverter.AnyPositive.name, OracleTextQueryConverter.AnyPositive.name, OracleTextQueryConverter.Negated.name, OracleTextQueryConverter.Negated.name]
        getQuery(countHits) == 'SELECT COUNT(*) FROM "ARTICLE" article_ WHERE (((CONTAINS(article_."TITLE",?,1) > 0 OR CONTAINS(article_."BODY",?,2) > 0) AND NOT (CONTAINS(article_."TITLE",?,3) > 0 OR CONTAINS(article_."BODY",?,4) > 0)))'
    }

    void "Oracle searches several fields for a phrase without excluding its words"() {
        given:
        def repository = articleRepository("""
    List<Article> findBySearchPhrase(String q);
    SearchResults<Article> searchBySearchPhrase(String q);
""", "ORACLE")
        def find = repository.getRequiredMethod("findBySearchPhrase", String)
        def search = repository.getRequiredMethod("searchBySearchPhrase", String)

        expect: "a - inside a phrase is part of it, so there is no exclusion clause"
        getQuery(find) == 'SELECT article_."ID",article_."TITLE",article_."BODY",article_."AUTHOR" FROM "ARTICLE" article_ WHERE ((CONTAINS(article_."TITLE",?,1) > 0 OR CONTAINS(article_."BODY",?,2) > 0))'
        converters(find) == [OracleTextQueryConverter.PhrasePositive.name, OracleTextQueryConverter.PhrasePositive.name]
        getQuery(search).contains('(SCORE(1) * 10 + SCORE(2) * 1) AS mn_score')
        !getQuery(search).contains('AND NOT')
    }

    void "Oracle JSON entities use CONTAINS with INPATH on the JSON search index"() {
        given:
        def repository = buildRepository('test.DocRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.annotation.EntityRepresentation;
import io.micronaut.data.model.search.SearchResults;

@MappedEntity
@Searchable
@EntityRepresentation(type = EntityRepresentation.Type.COLUMN, columnType = EntityRepresentation.ColumnType.JSON, column = "DATA")
class Doc {
    @Id
    private Long id;
    @SearchField
    private String title;
    @SearchField
    @com.fasterxml.jackson.annotation.JsonProperty("summary")
    private String body;
    @io.micronaut.data.annotation.Relation(io.micronaut.data.annotation.Relation.Kind.EMBEDDED)
    @com.fasterxml.jackson.annotation.JsonProperty("meta")
    private Info info;
    public Info getInfo() { return info; }
    public void setInfo(Info info) { this.info = info; }
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
}

@io.micronaut.data.annotation.Embeddable
class Info {
    @com.fasterxml.jackson.annotation.JsonProperty("note")
    private String text;
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
}

@JdbcRepository(dialect = Dialect.ORACLE)
interface DocRepository extends CrudRepository<Doc, Long> {
    SearchResults<Doc> searchByTitleSearch(String q);
    SearchResults<Doc> searchByBodySearch(String q);
    List<Doc> findByInfoTextSearch(String q);
}
""")

        expect:
        getQuery(repository.getRequiredMethod("searchByTitleSearch", String)).contains('WHERE (CONTAINS(doc_.DATA,\'(\' || ? || \') INPATH (/title)\',1) > 0)')
        getQuery(repository.getRequiredMethod("searchByTitleSearch", String)).contains("SCORE(1) AS mn_score")

        and: "a renamed property is searched under its serialized key"
        getQuery(repository.getRequiredMethod("searchByBodySearch", String)).contains('INPATH (/summary)')

        and: "every step of an embedded path is searched under its serialized key"
        getQuery(repository.getRequiredMethod("findByInfoTextSearch", String)).contains('INPATH (/meta/note)')
    }

    void "search(SearchQuery) is implemented by the runtime SearchQueryInterceptor"() {
        given:
        def repository = articleRepository("")

        when:
        def method = repository.getRequiredMethod("search", io.micronaut.data.model.search.SearchQuery)
        def paged = repository.getRequiredMethod("search", io.micronaut.data.model.search.SearchQuery, io.micronaut.data.model.Pageable)

        then:
        method.stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor"
        method.stringValue(DataMethod, DataMethod.META_MEMBER_RESULT_TYPE).get() == "io.micronaut.data.model.search.SearchResults"
        !method.hasAnnotation(io.micronaut.data.annotation.Query)
        paged.stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor"
        paged.stringValue(DataMethod, io.micronaut.data.annotation.TypeRole.PAGEABLE).isPresent()
    }

    void "highlightable search fields are projected by search methods returning SearchResults"() {
        given:
        def repository = buildRepository('test.PostRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.search.SearchResults;

@MappedEntity
@Searchable
class Post {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField(highlightable = true)
    private String title;
    @SearchField
    private String body;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PostRepository extends CrudRepository<Post, Long> {
    SearchResults<Post> searchBySearch(String q);
    SearchResults<Post> searchByBodySearch(String q);
    List<Post> findBySearch(String q);
}
""")

        expect:
        getQuery(repository.getRequiredMethod("searchBySearch", String)).contains("ts_headline('english',post_.\"title\",to_tsquery('english',?),'StartSel=<em>,StopSel=</em>') AS mn_hl_title")
        !getQuery(repository.getRequiredMethod("searchBySearch", String)).contains("mn_hl_body")
        // only the searched fields are highlighted
        !getQuery(repository.getRequiredMethod("searchByBodySearch", String)).contains("mn_hl_")
        !getQuery(repository.getRequiredMethod("findBySearch", String)).contains("ts_headline")
    }

    void "reactive and async search(SearchQuery) use the reactive and async interceptors"() {
        given:
        def reactive = buildRepository('test.ReactiveArticleRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.reactive.ReactorSearchRepository;
${ENTITY}
@JdbcRepository(dialect = Dialect.POSTGRES)
interface ReactiveArticleRepository extends ReactorSearchRepository<Article, Long> {
}
""")
        def async = buildRepository('test.AsyncArticleRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.async.AsyncSearchRepository;
${ENTITY}
@JdbcRepository(dialect = Dialect.POSTGRES)
interface AsyncArticleRepository extends AsyncSearchRepository<Article, Long> {
}
""")

        expect:
        reactive.getRequiredMethod("search", io.micronaut.data.model.search.SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.reactive.SearchQueryReactiveInterceptor"
        async.getRequiredMethod("search", io.micronaut.data.model.search.SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.async.SearchQueryAsyncInterceptor"
        reactive.getRequiredMethod("countHits", io.micronaut.data.model.search.SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.reactive.SearchQueryReactiveInterceptor"
        async.getRequiredMethod("countHits", io.micronaut.data.model.search.SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.async.SearchQueryAsyncInterceptor"
        reactive.getRequiredMethod("search", String).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.intercept.reactive.FindOneReactiveInterceptor"
        async.getRequiredMethod("search", String).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.intercept.async.FindOneAsyncInterceptor"
        reactive.getRequiredMethod("countHits", String).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.intercept.reactive.CountReactiveInterceptor"
        async.getRequiredMethod("countHits", String).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.intercept.async.CountAsyncInterceptor"
        articleRepository('').getRequiredMethod("countHits", io.micronaut.data.model.search.SearchQuery).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor"
    }

    void "a Score parameter restricts the relevance score"() {
        given:
        def repository = articleRepository("""
    SearchResults<Article> searchByTitleSearch(String q, io.micronaut.data.model.vector.search.Score minScore);
    List<Article> findBySearch(String q, io.micronaut.data.model.vector.search.Score minScore);
""")
        def search = repository.getRequiredMethod("searchByTitleSearch", String, io.micronaut.data.model.vector.search.Score)
        def find = repository.getRequiredMethod("findBySearch", String, io.micronaut.data.model.vector.search.Score)

        expect:
        getQuery(search).contains("WHERE (setweight(to_tsvector('english',coalesce(article_.\"title\",'')),'A') @@ to_tsquery('english',?) AND ts_rank_cd(setweight(to_tsvector('english',coalesce(article_.\"title\",'')),'A'),to_tsquery('english',?)) >= ?)")
        getQuery(find).contains(" >= ?)")
        // the score projection, the match, the score restriction and the order bind the query; the Score binds plainly
        converters(search).size() == 5
        converters(search).count { it == null } == 1
        converters(search).count { it == PostgresTsQueryConverter.Any.name } == 4
    }

    void "a @Language property selects the text search configuration per row"() {
        given:
        def repository = buildRepository('test.PostRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.Language;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.search.SearchResults;

@MappedEntity
@Searchable(language = "german")
class Post {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @Language
    private String lang;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getLang() { return lang; }
    public void setLang(String lang) { this.lang = lang; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PostRepository extends CrudRepository<Post, Long> {
    SearchResults<Post> searchBySearch(String q);
}
""")

        expect:
        getQuery(repository.getRequiredMethod("searchBySearch", String)).contains("to_tsvector(mn_regconfig(coalesce(nullif(post_.\"lang\",''),'german')),coalesce(post_.\"title\",'')) @@ to_tsquery('german',?)")
    }

    void "the SearchNative keyword binds the query string unparsed"() {
        given:
        def repository = articleRepository("""
    List<Article> findByTitleSearchNative(String query);
    List<Article> findBySearchNative(String query);
""")
        def titled = repository.getRequiredMethod("findByTitleSearchNative", String)
        def all = repository.getRequiredMethod("findBySearchNative", String)

        expect:
        getQuery(titled).contains("to_tsquery('english',?)")
        converters(titled) == [PostgresTsQueryConverter.Native.name]
        converters(all) == [PostgresTsQueryConverter.Native.name]
        PostgresTsQueryConverter.render("programming & !kotlin", MatchMode.NATIVE) == "programming & !kotlin"
        OracleTextQueryConverter.render("programming NOT kotlin", MatchMode.NATIVE, OracleTextQueryConverter.Part.FULL) == "programming NOT kotlin"

        when:
        def oracle = articleRepository("""
    List<Article> findBySearchNative(String query);
""", "ORACLE")

        then:
        getQuery(oracle.getRequiredMethod("findBySearchNative", String)) == 'SELECT article_."ID",article_."TITLE",article_."BODY",article_."AUTHOR" FROM "ARTICLE" article_ WHERE ((CONTAINS(article_."TITLE",?,1) > 0 OR CONTAINS(article_."BODY",?,2) > 0))'
        converters(oracle.getRequiredMethod("findBySearchNative", String)) == [OracleTextQueryConverter.Native.name, OracleTextQueryConverter.Native.name]
    }

    void "a derived hybrid finder records its fields and vector property and runs through the search query interceptor"() {
        given:
        def repository = buildRepository('test.HybridRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.vector.search.Score;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable
class Doc {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @SearchField
    private String body;
    private String category;
    @jakarta.persistence.Column(length = 3)
    private Vector embedding;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public Vector getEmbedding() { return embedding; }
    public void setEmbedding(Vector embedding) { this.embedding = embedding; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface HybridRepository extends CrudRepository<Doc, Long> {
    SearchResults<Doc> hybridSearchByTitleSearchAndEmbeddingNear(String query, Vector vector);
    SearchResults<Doc> hybridSearchBySearchAndEmbeddingNear(String query, Vector vector, Pageable pageable);
    SearchResults<Doc> searchByTitleSearchAndEmbeddingNear(String query, Vector vector, Score maxDistance);
    List<Doc> searchByTitleSearchAndEmbeddingNear(String query, Vector vector, Double maxDistance);
}
""")
        def titled = repository.getRequiredMethod("hybridSearchByTitleSearchAndEmbeddingNear", String, Vector)
        def all = repository.getRequiredMethod("hybridSearchBySearchAndEmbeddingNear", String, Vector, Pageable)
        def scored = repository.getRequiredMethod("searchByTitleSearchAndEmbeddingNear", String, Vector, Score)
        def filtered = repository.getRequiredMethod("searchByTitleSearchAndEmbeddingNear", String, Vector, Double)

        expect:
        titled.stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor"
        titled.stringValues(HybridSearchMethod, "fields") == ["title"] as String[]
        titled.stringValue(HybridSearchMethod, "vectorProperty").get() == "embedding"
        titled.stringValue(HybridSearchMethod, "queryParameter").get() == "query"
        all.stringValues(HybridSearchMethod, "fields").length == 0
        all.stringValue(HybridSearchMethod, "vectorProperty").get() == "embedding"

        and: "without the hybridSearch prefix the method stays a vector search filtered by the text match, whatever its result"
        !scored.hasAnnotation(HybridSearchMethod)
        scored.stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() != "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor"
        getQuery(scored).contains("@@")
        getQuery(scored).contains("<=>")
        !filtered.hasAnnotation(HybridSearchMethod)
        filtered.stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() != "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor"
    }

    void "a hybridSearch method without the hybrid shape fails the compilation: #description"() {
        when:
        buildRepository('test.HybridRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.vector.search.Score;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable
class Doc {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @SearchField
    private String body;
    private String category;
    @jakarta.persistence.Column(length = 3)
    private Vector embedding;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public Vector getEmbedding() { return embedding; }
    public void setEmbedding(Vector embedding) { this.embedding = embedding; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface HybridRepository extends CrudRepository<Doc, Long> {
    ${method};
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A hybrid search method has the form")
        e.message.contains(message)

        where:
        description           | method                                                                                    | message
        "a limit"             | "SearchResults<Doc> hybridSearchTop5ByTitleSearchAndEmbeddingNear(String q, Vector v)"    | "a limit such as Top5 or another predicate is not supported"
        "another predicate"   | "SearchResults<Doc> hybridSearchByTitleSearchAndCategoryAndEmbeddingNear(String q, Vector v)" | "categoryAndEmbedding is not a Vector property of Doc"
        "a second text field" | "SearchResults<Doc> hybridSearchByTitleSearchAndBodySearchAndEmbeddingNear(String q, Vector v)" | "bodySearchAndEmbedding is not a Vector property of Doc"
        "a list result"       | "List<Doc> hybridSearchByTitleSearchAndEmbeddingNear(String q, Vector v)"                 | "it must return SearchResults"
        "a distance argument" | "SearchResults<Doc> hybridSearchByTitleSearchAndEmbeddingNear(String q, Vector v, Double d)" | "it takes the search string and the query vector"
        "a non-search field"  | "SearchResults<Doc> hybridSearchByCategorySearchAndEmbeddingNear(String q, Vector v)"     | "category is not a @SearchField property of Doc"
        "a non-vector field"  | "SearchResults<Doc> hybridSearchByTitleSearchAndBodyNear(String q, Vector v)"             | "body is not a Vector property of Doc"
        "a specification"     | "SearchResults<Doc> hybridSearchByTitleSearchAndEmbeddingNear(String q, Vector v, io.micronaut.data.repository.jpa.criteria.PredicateSpecification<Doc> spec)" | "the parameter spec would be ignored"
        "a second pageable"   | "SearchResults<Doc> hybridSearchByTitleSearchAndEmbeddingNear(String q, Vector v, Pageable p1, Pageable p2)" | "would be ignored"
    }

    void "a hybrid finder gets the checks of a derived search: #description"() {
        when:
        buildRepository('test.HybridRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
${annotations}
class Doc {
    @Id
    @GeneratedValue
    private Long id;
    ${titleAnnotation}
    private String title;
    @jakarta.persistence.Column(length = 3)
    private Vector embedding;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Vector getEmbedding() { return embedding; }
    public void setEmbedding(Vector embedding) { this.embedding = embedding; }
}

@JdbcRepository(dialect = Dialect.${dialect})
interface HybridRepository extends CrudRepository<Doc, Long> {
    SearchResults<Doc> hybridSearchBySearchAndEmbeddingNear(String query, Vector vector);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains(message)

        where:
        description                | annotations   | titleAnnotation | dialect    | message
        "no search fields"         | "@Searchable" | ""              | "ORACLE"   | "declares no @SearchField properties to search"
        "not searchable"           | ""            | ""              | "ORACLE"   | "declares no @SearchField properties to search"
        "no full-text search"      | "@Searchable" | "@SearchField"  | "MYSQL"    | "Full-text search is not supported by dialect: MYSQL"
    }

    void "a searchBy...SearchAnd...Near method without a distance is not a hybrid finder"() {
        when:
        buildRepository('test.HybridRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

@MappedEntity
@Searchable
class Doc {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @jakarta.persistence.Column(length = 3)
    private Vector embedding;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Vector getEmbedding() { return embedding; }
    public void setEmbedding(Vector embedding) { this.embedding = embedding; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface HybridRepository extends CrudRepository<Doc, Long> {
    SearchResults<Doc> searchByTitleSearchAndEmbeddingNear(String query, Vector vector);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Insufficient arguments to method criteria: Near")
    }

    void "search(String) of an entity that is not searchable stays a finder by the parameter name"() {
        given:
        def repository = buildRepository('test.PersonRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@MappedEntity
class Person {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PersonRepository extends CrudRepository<Person, Long> {
    List<Person> search(String name);
}
""")

        expect:
        getQuery(repository.getRequiredMethod("search", String)).endsWith('WHERE (person_."name" = ?)')
    }

    void "a search over every field requires a text parameter"() {
        when:
        articleRepository("List<Article> findBySearch(Long query);")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Parameter [java.lang.Long query] of a Search over every search field must be a String")
    }

    void "a SearchResults text search cannot page a fetch join of a to-many association"() {
        when:
        buildRepository('test.ShelfRepository', """
import io.micronaut.data.annotation.Join;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.search.SearchResults;

@MappedEntity
@Searchable
class Shelf {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "shelf")
    private List<Chapter> chapters;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public List<Chapter> getChapters() { return chapters; }
    public void setChapters(List<Chapter> chapters) { this.chapters = chapters; }
}

@MappedEntity
class Chapter {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private Shelf shelf;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Shelf getShelf() { return shelf; }
    public void setShelf(Shelf shelf) { this.shelf = shelf; }
}

@JdbcRepository(dialect = Dialect.ORACLE)
interface ShelfRepository extends CrudRepository<Shelf, Long> {
    @Join("chapters")
    SearchResults<Shelf> searchByTitleSearch(String q, Pageable pageable);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A SearchResults text search cannot fetch join a to-many association and take a Pageable")
    }

    void "a vector search filtered by a text match records that it scores by distance"() {
        given:
        def repository = buildRepository('test.DocRepository', """
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.vector.FloatVector;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.vector.search.Score;
import io.micronaut.data.model.search.SearchResults;
import jakarta.persistence.Column;

@MappedEntity
@Searchable
class Doc {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @Column(length = 3)
    private FloatVector embedding;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public FloatVector getEmbedding() { return embedding; }
    public void setEmbedding(FloatVector embedding) { this.embedding = embedding; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface DocRepository extends CrudRepository<Doc, Long> {
    SearchResults<Doc> searchByTitleSearchAndEmbeddingNear(String q, Vector vector, Score maxDistance);
    SearchResults<Doc> searchByTitleSearch(String q);
}
""")
        def vectorType = Class.forName("io.micronaut.data.model.vector.Vector")
        def scoreType = Class.forName("io.micronaut.data.model.vector.search.Score")

        expect:
        repository.getRequiredMethod("searchByTitleSearchAndEmbeddingNear", String, vectorType, scoreType)
                .getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_VECTOR_SCORE)
        !repository.getRequiredMethod("searchByTitleSearch", String)
                .getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_VECTOR_SCORE)
    }

    void "Oracle rejects a search keyword on a property without @SearchField"() {
        when:
        articleRepository("List<Article> findByAuthorSearch(String q);", "ORACLE")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Property [author] of test.Article is not a @SearchField property")
    }

    void "a Score minimum cannot restrict a predicate combined with Or"() {
        when:
        articleRepository("SearchResults<Article> ${method}(String a, String b, io.micronaut.data.model.vector.search.Score minScore);", "ORACLE")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A Score parameter cannot restrict a predicate combined with Or")

        where:
        method << ["searchByTitleSearchOrBodySearch", "searchByTitleSearchOrAuthor"]
    }

    void "a Score parameter cannot restrict a delete"() {
        when:
        articleRepository("void deleteByTitleSearch(String q, io.micronaut.data.model.vector.search.Score minScore);", "ORACLE")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("A Score parameter cannot restrict a delete")
    }

    void "Oracle rejects searching a JSON key that is not a plain identifier"() {
        when:
        buildRepository('test.KeyDocRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.annotation.EntityRepresentation;

@MappedEntity
@Searchable
@EntityRepresentation(type = EntityRepresentation.Type.COLUMN, columnType = EntityRepresentation.ColumnType.JSON, column = "DATA")
class KeyDoc {
    @Id
    private Long id;
    @SearchField
    @com.fasterxml.jackson.annotation.JsonProperty("first-name")
    private String firstName;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getFirstName() { return firstName; }
    public void setFirstName(String firstName) { this.firstName = firstName; }
}

@JdbcRepository(dialect = Dialect.ORACLE)
interface KeyDocRepository extends CrudRepository<KeyDoc, Long> {
    List<KeyDoc> findByFirstNameSearch(String q);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("its JSON key [first-name] is not made of letters, digits and underscores")
    }

    void "a property can repeat @SearchField and keeps weight, fuzzy and highlightable"() {
        given:
        def repository = buildRepository('test.TwiceRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.SearchFieldType;
import io.micronaut.data.annotation.search.SearchWeight;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.repository.SearchRepository;

@MappedEntity
@Searchable
class Twice {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField(weight = SearchWeight.HIGH, highlightable = true)
    @SearchField(type = SearchFieldType.KEYWORD, fuzzy = true)
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface TwiceRepository extends CrudRepository<Twice, Long>, SearchRepository<Twice, Long> {
    SearchResults<Twice> searchByTitleSearch(String q);
}
""")
        def derived = repository.getRequiredMethod("searchByTitleSearch", String)
        def search = repository.getRequiredMethod("search", String)

        expect:
        getQuery(derived).contains("setweight(to_tsvector('english',coalesce(twice_.\"title\",'')),'A')")
        getQuery(derived).contains("ts_headline(")
        getQuery(search).contains("setweight(to_tsvector('english',coalesce(twice_.\"title\",'')),'A')")
        getQuery(search).contains("ts_headline(")
    }

    void "the reactive streams search methods emit a single result"() {
        given:
        def repository = buildRepository('test.StreamsArticleRepository', """
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.reactive.ReactiveStreamsSearchRepository;
${ENTITY}
@JdbcRepository(dialect = Dialect.POSTGRES)
interface StreamsArticleRepository extends ReactiveStreamsSearchRepository<Article, Long> {
}
""")

        expect:
        [repository.getRequiredMethod("search", String),
         repository.getRequiredMethod("search", String, Pageable),
         repository.getRequiredMethod("search", io.micronaut.data.model.search.SearchQuery),
         repository.getRequiredMethod("search", io.micronaut.data.model.search.SearchQuery, Pageable),
         repository.getRequiredMethod("countHits", String)].every { it.hasAnnotation(SingleResult) }
        repository.getRequiredMethod("search", String).stringValue(DataMethod, DataMethod.META_MEMBER_INTERCEPTOR).get() == "io.micronaut.data.intercept.reactive.FindOneReactiveInterceptor"
    }

    void "a coroutine SearchResults finder compiled through kapt stubs is scored like its blocking counterpart"() {
        given: 'the Java stub kapt generates for a suspend fun returns Object and takes a Continuation'
        def repository = articleRepository("""
    Object searchByTitleSearch(String q, kotlin.coroutines.Continuation<? super SearchResults<Article>> continuation);
    Object searchByBodySearch(String q, Pageable pageable, kotlin.coroutines.Continuation<? super SearchResults<Article>> continuation);
""")
        def unpaged = repository.getRequiredMethod("searchByTitleSearch", String, kotlin.coroutines.Continuation)
        def paged = repository.getRequiredMethod("searchByBodySearch", String, Pageable, kotlin.coroutines.Continuation)

        expect:
        getQuery(unpaged).contains(' AS mn_score FROM ')
        getQuery(unpaged).contains(' ORDER BY ts_rank_cd(')
        getQuery(paged).contains(' AS mn_score FROM ')
        paged.getAnnotation(DataMethod).isTrue(DataMethodQuery.META_MEMBER_SCORE_ORDER)
    }
}
