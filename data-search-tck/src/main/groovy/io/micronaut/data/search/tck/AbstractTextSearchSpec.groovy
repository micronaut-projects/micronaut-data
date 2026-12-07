/*
 * Copyright 2017-2026 original authors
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
package io.micronaut.data.search.tck

import io.micronaut.context.ApplicationContext
import io.micronaut.data.model.CursoredPageable
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.model.search.SearchCapability
import io.micronaut.data.model.search.SearchQuery
import io.micronaut.data.model.search.SearchSyntax
import io.micronaut.data.model.search.UnsupportedSearchFeatureException
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.vector.search.Score
import io.micronaut.data.runtime.search.SearchCapabilities
import io.micronaut.data.runtime.search.SearchIndexOperations
import org.jspecify.annotations.Nullable
import io.micronaut.data.search.tck.entities.Book
import io.micronaut.data.search.tck.repositories.BookPhraseSearchRepository
import io.micronaut.data.search.tck.repositories.BookPrefixSearchRepository
import io.micronaut.data.search.tck.repositories.BookSearchRepository
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import static org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * The shared full-text search test kit. A backend passes the suite by implementing
 * {@link BookSearchRepository} and reporting the {@link SearchCapability capabilities} it supports;
 * tests of unsupported capabilities are skipped.
 */
abstract class AbstractTextSearchSpec extends Specification {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(properties)

    /**
     * @return The repository under test, a {@link BookSearchRepository} or a repository of an entity
     * with the same properties as {@link Book} when the backend needs its own entity annotations
     */
    abstract def getBookSearchRepository()

    /**
     * Creates the entity the repository under test stores.
     *
     * @param title The title
     * @param description The description
     * @param author The author
     * @param pages The pages
     * @return The entity
     */
    def newBook(String title, String description, String author, int pages) {
        return new Book(title, description, author, pages)
    }

    /**
     * Waits until the backend has indexed every saved entity, for stores that index asynchronously.
     */
    void awaitIndexing() {
    }

    /**
     * Waits until asynchronously replicated updates become visible to text queries.
     */
    void awaitSearchVisibility(Closure<Boolean> condition) {
        awaitIndexing()
        assert condition.call()
    }

    /**
     * @return The capabilities the backend supports beyond term matching and score ordering
     */
    Set<SearchCapability> capabilities() {
        return EnumSet.of(SearchCapability.PHRASE, SearchCapability.PREFIX, SearchCapability.FIELD_SCOPE, SearchCapability.HIGHLIGHT, SearchCapability.VECTOR, SearchCapability.MIN_SCORE)
    }

    /**
     * @return Whether the backend stems words, so that {@code breads} matches {@code bread}
     */
    boolean supportsStemming() {
        return true
    }

    /**
     * @return The value of the {@code @Language} property that disables stemming for a row, or {@code null}
     * when the backend ignores the per-row language
     */
    @Nullable
    String noStemmingLanguage() {
        return "simple"
    }

    /**
     * @return The {@code SearchQuery.language} that analyses a query without stemming, or {@code null} when
     * the backend has no query language override; the {@link #noStemmingLanguage()} by default
     */
    @Nullable
    String noStemmingQueryLanguage() {
        return noStemmingLanguage()
    }

    /**
     * @return A query in the backend's own syntax matching the books about programming other than the Kotlin
     * one, or {@code null} when the backend has no native syntax to test
     */
    @Nullable
    String nativeProgrammingWithoutKotlinQuery() {
        return null
    }

    /**
     * @return The index operations of the backend, or {@code null} when it has none; the first
     * {@link SearchIndexOperations} bean by default
     */
    @Nullable
    SearchIndexOperations searchIndexOperations() {
        def beans = context.getBeansOfType(SearchIndexOperations)
        return beans.isEmpty() ? null : beans.iterator().next()
    }

    /**
     * @return The capabilities the backend reports at runtime: the one {@link SearchCapabilities} bean of the
     * spec's context by default
     */
    SearchCapabilities searchCapabilities() {
        // one store per spec context, so exactly one bean answers for the backend under test
        return context.getBean(SearchCapabilities)
    }

    /**
     * @return Whether the backend pages with a cursor ({@code search_after} on the document stores)
     */
    boolean supportsCursoredPaging() {
        return true
    }

    /**
     * @return Whether an unsorted page of hits orders equal scores by the identity, as the SQL stores do;
     * the document stores leave the order of equal scores to the store
     */
    boolean breaksScoreTiesByIdentity() {
        return true
    }

    /**
     * @return Whether {@code SearchAll} over several search fields matches terms spread across the
     * fields; Oracle requires every term within one field
     */
    boolean allTermsAcrossFields() {
        return true
    }

    void setup() {
        bookSearchRepository.deleteAll()
        bookSearchRepository.saveAll([
                newBook("The Rust Programming Language", "Learn systems programming with Rust", "Klabnik", 560),
                newBook("Programming Kotlin", "Kotlin for the JVM and beyond", "Subramaniam", 460),
                newBook("Java Concurrency in Practice", "Threads and locks for the Java programmer", "Goetz", 400),
                newBook("Cooking with Coffee", "Recipes and desserts made with coffee beans", "Bean", 120),
                newBook("Baking Bread", "Sourdough and yeast breads for the home baker", "Dough", 220),
        ])
        awaitIndexing()
    }

    void "the backend reports the capabilities the specs exercise"() {
        given:
        def reported = searchCapabilities()
        def entityType = newBook("Title", "Description", "Author", 1).getClass()

        expect:
        reported.getSearchCapabilities(entityType) == capabilities()
        capabilities().every { reported.supports(entityType, it) }
    }

    void cleanup() {
        bookSearchRepository.deleteAll()
    }

    void "an entity without @Searchable reports no capabilities"() {
        given:
        def reported = searchCapabilities()

        expect:
        reported.getSearchCapabilities(io.micronaut.data.search.tck.entities.Shelf).isEmpty()
        !reported.supports(io.micronaut.data.search.tck.entities.Shelf, SearchCapability.PHRASE)
    }

    void "search matches any term across every search field ordered by relevance"() {
        when:
        def results = bookSearchRepository.search("programming")

        then:
        results.results().size() == 2
        results.totalHits() == 2
        results.results()*.entity()*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
        results.results().every { it.score().value() > 0 }
        results.results().every { it.similarity() == null }
        results.results().every { it.highlights().isEmpty() }
        results.results()[0].score().value() >= results.results()[1].score().value()
        results.maxScore() == results.results()[0].score()
        // the title and the description of the Rust book both match
        results.results()[0].entity().title == "The Rust Programming Language"
    }

    void "search string grammar supports OR and negation"() {
        expect:
        bookSearchRepository.search("bread OR coffee").results()*.entity()*.title as Set == ["Cooking with Coffee", "Baking Bread"] as Set
        bookSearchRepository.search("coffee -recipes").results().isEmpty()
        bookSearchRepository.search("coffee -sourdough").results()*.entity()*.title == ["Cooking with Coffee"]
    }

    void "an alternative made only of negated terms matches nothing"() {
        expect:
        bookSearchRepository.search("-coffee").results().isEmpty()
        bookSearchRepository.countHits("-coffee") == 0
        bookSearchRepository.search("bread OR -coffee").results()*.entity()*.title == ["Baking Bread"]
    }

    void "search with no match returns empty results"() {
        expect:
        bookSearchRepository.search("nothingmatchesthis").results().isEmpty()
        bookSearchRepository.search("nothingmatchesthis").maxScore() == null
        bookSearchRepository.countHits("nothingmatchesthis") == 0
        bookSearchRepository.search("").results().isEmpty()
    }

    void "countHits counts the matches"() {
        expect:
        bookSearchRepository.countHits("programming") == 2
        bookSearchRepository.countHits("java") == 1
        bookSearchRepository.countBySearchAll("programming kotlin") == 1
        bookSearchRepository.countBySearchAll("programming rust") == 1
    }

    void "pages of hits with equal scores neither repeat nor skip a hit"() {
        assumeTrue(breaksScoreTiesByIdentity())

        given: "three books that score the same"
        bookSearchRepository.saveAll([
                newBook("Zanzibar Spices", "Zanzibar Spices", "First", 100),
                newBook("Zanzibar Spices", "Zanzibar Spices", "Second", 100),
                newBook("Zanzibar Spices", "Zanzibar Spices", "Third", 100),
        ])
        awaitIndexing()

        when:
        def pages = (0..2).collect { bookSearchRepository.search("zanzibar", Pageable.from(it, 1)) }

        then:
        pages.every { it.results().size() == 1 }
        pages.collect { it.results()[0].entity().author } as Set == ["First", "Second", "Third"] as Set
    }

    void "search with a pageable limits the results"() {
        when:
        def page = bookSearchRepository.search("programming OR java OR coffee", Pageable.from(0, 2, Sort.of(Sort.Order.asc("title"))))

        then:
        page.results().size() == 2
        page.results()*.entity()*.title == ["Cooking with Coffee", "Java Concurrency in Practice"]

        when:
        def all = bookSearchRepository.searchBySearch("programming OR java OR coffee", Pageable.unpaged())

        then:
        all.results().size() == 4
    }

    void "stemming matches inflected words"() {
        assumeTrue(supportsStemming())

        expect:
        bookSearchRepository.search("breads").results()*.entity()*.title == ["Baking Bread"]
        bookSearchRepository.findByTitleSearch("languages")*.title == ["The Rust Programming Language"]
    }

    void "derived finder with the Search keyword matches one property"() {
        expect:
        bookSearchRepository.findByTitleSearch("programming")*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
    }

    void "a property keyword searches only that property"() {
        assumeTrue(capabilities().contains(SearchCapability.FIELD_SCOPE))

        expect:
        // 'systems' only appears in the description
        bookSearchRepository.findByTitleSearch("systems").isEmpty()
    }

    void "SearchAll requires every term"() {
        when:
        def results = bookSearchRepository.searchByTitleSearchAll("programming language")

        then:
        results.results()*.entity()*.title == ["The Rust Programming Language"]
        results.results()[0].score().value() > 0

        expect:
        bookSearchRepository.searchByTitleSearchAll("programming kotlin").results()*.entity()*.title == ["Programming Kotlin"]
        bookSearchRepository.searchByTitleSearchAll("programming coffee").results().isEmpty()
    }

    void "SearchAll over every search field follows the store's rule for terms in different fields"() {
        expect: "cooking is only in the title of the coffee book and beans only in its description"
        bookSearchRepository.countBySearchAll("cooking beans") == (allTermsAcrossFields() ? 1 : 0)
    }

    void "SearchPhrase requires adjacent terms in order"() {
        assumeTrue(capabilities().contains(SearchCapability.PHRASE))
        def repository = bookSearchRepository

        expect:
        repository.searchByDescriptionSearchPhrase("coffee beans").results()*.entity()*.title == ["Cooking with Coffee"]
        repository.searchByDescriptionSearchPhrase("beans coffee").results().isEmpty()
        repository.searchByDescriptionSearchPhrase("systems programming").results()*.entity()*.title == ["The Rust Programming Language"]
    }

    void "a phrase does not match across the end of one field and the start of the next"() {
        assumeTrue(capabilities().contains(SearchCapability.PHRASE))

        expect: "the title ends with Language and the description starts with Learn"
        bookSearchRepository.search('"language learn"').results().isEmpty()
        bookSearchRepository.search('"rust programming"').results()*.entity()*.title == ["The Rust Programming Language"]
        bookSearchRepository.search("language learn").results()*.entity()*.title == ["The Rust Programming Language"]
    }

    void "SearchPrefix matches the start of words"() {
        assumeTrue(capabilities().contains(SearchCapability.PREFIX))
        def repository = bookSearchRepository

        expect:
        repository.findByTitleSearchPrefix("prog")*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
        repository.findByTitleSearchPrefix("kot")*.title == ["Programming Kotlin"]
        // a whole word as long as its stem, program for programming: a longer prefix finds nothing where the analyzer stems
        repository.findByTitleSearchPrefix("program kot")*.title == ["Programming Kotlin"]
        repository.findByTitleSearchPrefix("xyz").isEmpty()
    }

    void "search predicates combine with ordinary predicates"() {
        expect:
        bookSearchRepository.findBySearchAndAuthor("programming", "Klabnik")*.title == ["The Rust Programming Language"]
        bookSearchRepository.findBySearchAndAuthor("programming", "Nobody").isEmpty()
        bookSearchRepository.findByTitleSearchAndPagesGreaterThan("programming", 500)*.title == ["The Rust Programming Language"]
        bookSearchRepository.findBySearchOrderByPages("programming OR java")*.title == ["Java Concurrency in Practice", "Programming Kotlin", "The Rust Programming Language"]
    }

    void "search with a SearchQuery searches every field ordered by relevance"() {
        when:
        def results = bookSearchRepository.search(SearchQuery.of("programming"))

        then:
        results.results()*.entity()*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
        results.totalHits() == 2
        results.results().every { it.score().value() > 0 }
        results.results()[0].score().value() >= results.results()[1].score().value()
        results.results()[0].entity().title == "The Rust Programming Language"
        bookSearchRepository.search(SearchQuery.of("nothingmatchesthis")).results().isEmpty()
    }

    void "search with a SearchQuery restricts the fields and the match mode"() {
        assumeTrue(capabilities().contains(SearchCapability.FIELD_SCOPE))

        expect:
        // 'systems' only appears in the description
        bookSearchRepository.search(SearchQuery.builder("systems").fields("title").build()).results().isEmpty()
        bookSearchRepository.search(SearchQuery.builder("systems").fields("description").build()).results()*.entity()*.title == ["The Rust Programming Language"]
        bookSearchRepository.search(SearchQuery.builder("programming language").mode(MatchMode.ALL).build()).results()*.entity()*.title == ["The Rust Programming Language"]
        bookSearchRepository.search(SearchQuery.builder("programming coffee").mode(MatchMode.ALL).build()).results().isEmpty()
        bookSearchRepository.countHits(SearchQuery.of("programming")) == 2
        bookSearchRepository.countHits(SearchQuery.of("nothingmatchesthis")) == 0
        bookSearchRepository.countHits(SearchQuery.builder("systems").fields("title").build()) == 0
        bookSearchRepository.countHits(SearchQuery.builder("systems").fields("description").build()) == 1
        bookSearchRepository.countHits(SearchQuery.builder("programming language").mode(MatchMode.ALL).build()) == 1
    }

    void "search with a SearchQuery honours the phrase and prefix modes"() {
        expect:
        !capabilities().contains(SearchCapability.PHRASE) ||
            bookSearchRepository.search(SearchQuery.builder("coffee beans").mode(MatchMode.PHRASE).build()).results()*.entity()*.title == ["Cooking with Coffee"]
        !capabilities().contains(SearchCapability.PHRASE) ||
            bookSearchRepository.search(SearchQuery.builder("beans coffee").mode(MatchMode.PHRASE).build()).results().isEmpty()
        !capabilities().contains(SearchCapability.PREFIX) ||
            bookSearchRepository.search(SearchQuery.builder("kot").mode(MatchMode.PREFIX).build()).results()*.entity()*.title == ["Programming Kotlin"]
    }

    void "search with a SearchQuery and a pageable limits the results"() {
        when:
        def page = bookSearchRepository.search(SearchQuery.of("programming OR java OR coffee"), Pageable.from(0, 2, Sort.of(Sort.Order.asc("title"))))

        then:
        page.results().size() == 2
        page.results()*.entity()*.title == ["Cooking with Coffee", "Java Concurrency in Practice"]

        when:
        def best = bookSearchRepository.search(SearchQuery.of("programming OR java OR coffee"), Pageable.from(0, 1))

        then:
        best.results().size() == 1
        best.results()[0].score().value() > 0
    }

    void "search with a SearchQuery rejects an unsorted cursored page"() {
        when:
        bookSearchRepository.search(SearchQuery.of("programming"), CursoredPageable.from(2, Sort.UNSORTED))

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("cannot be paged with an unsorted cursor")
    }

    void "search with a SearchQuery drops hits below the minimum score"() {
        assumeTrue(capabilities().contains(SearchCapability.MIN_SCORE))

        given:
        def all = bookSearchRepository.search(SearchQuery.of("programming"))
        def top = all.results()[0].score().value()

        expect:
        bookSearchRepository.search(SearchQuery.builder("programming").minScore(top).build()).results()*.entity()*.title == ["The Rust Programming Language"]
        bookSearchRepository.search(SearchQuery.builder("programming").minScore(top * 10 + 1).build()).results().isEmpty()
        bookSearchRepository.countHits(SearchQuery.builder("programming").minScore(top).build()) == 1
        bookSearchRepository.countHits(SearchQuery.builder("programming").minScore(top * 10 + 1).build()) == 0
    }

    void "search with a SearchQuery rejects a minimum score the store cannot restrict on"() {
        assumeTrue(!capabilities().contains(SearchCapability.MIN_SCORE))

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").minScore(0.1).build())

        then:
        thrown(UnsupportedSearchFeatureException)
    }

    void "search with a SearchQuery rejects highlighting a property that is not a search field"() {
        when:
        bookSearchRepository.search(SearchQuery.builder("programming").highlight("author").build())

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("'author'")
    }

    void "search with a SearchQuery rejects a field that is not a search field"() {
        when:
        bookSearchRepository.search(SearchQuery.builder("programming").fields("author").build())

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("'author'")
        e.message.contains("is not a @SearchField")
    }

    void "search with a SearchQuery rejects a boost of a property that is not a search field"() {
        when:
        bookSearchRepository.search(SearchQuery.builder("programming").boost("titel", 2d).build())

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("'titel'")
        e.message.contains("is not a @SearchField")
    }

    void "search with a SearchQuery rejects field scoping the store cannot honour"() {
        assumeTrue(!capabilities().contains(SearchCapability.FIELD_SCOPE))

        when:
        bookSearchRepository.search(SearchQuery.builder("systems").fields("title").build())

        then:
        thrown(UnsupportedSearchFeatureException)
    }

    void "search with a SearchQuery rejects options the operation cannot honour"() {
        expect:
        // a store without query-time boosts, a selectable edit distance or a query language rejects them
        rejects(SearchQuery.builder("programming").boost("title", 2).build()) == !capabilities().contains(SearchCapability.BOOST)
        rejects(SearchQuery.builder("kotlimm").fuzzy(2).build()) == !capabilities().contains(SearchCapability.FUZZINESS)
        rejects(SearchQuery.builder("programming").language(noStemmingQueryLanguage() ?: "simple").build()) == !capabilities().contains(SearchCapability.LANGUAGE_OVERRIDE)
    }

    void "the native syntax passes the query string to the store unparsed"() {
        assumeTrue(nativeProgrammingWithoutKotlinQuery() != null)

        expect:
        bookSearchRepository.findByTitleSearchNative(nativeProgrammingWithoutKotlinQuery())*.title == ["The Rust Programming Language"]
        bookSearchRepository.search(SearchQuery.builder(nativeProgrammingWithoutKotlinQuery()).syntax(SearchSyntax.NATIVE).build()).results()*.entity()*.title == ["The Rust Programming Language"]
        SearchQuery.builder("x").syntax(SearchSyntax.NATIVE).build().mode == MatchMode.NATIVE
    }

    void "the index operations drop, create and sync the search index"() {
        def operations = searchIndexOperations()
        assumeTrue(operations != null)
        def type = newBook("x", "x", "x", 1).getClass()

        expect:
        operations.exists(type)

        when:
        operations.drop(type)

        then:
        !operations.exists(type)

        when: "dropping an index that is gone does nothing"
        operations.drop(type)

        then:
        noExceptionThrown()
        !operations.exists(type)

        when: "the index is created again and a new book indexed"
        operations.create(type)
        operations.sync(type)
        bookSearchRepository.save(newBook("The Rebuilt Index Guide", "Indexes after a rebuild", "Builder", 90))
        operations.sync(type)
        awaitIndexing()

        then:
        operations.exists(type)
        bookSearchRepository.findByTitleSearch("rebuilt")*.title == ["The Rebuilt Index Guide"]

        when: "an index that exists is created again or recreated; a document store's index holds its documents, so they go with it"
        operations.create(type)
        operations.recreate(type)
        operations.sync(type)

        then:
        operations.exists(type)
    }

    void "a language override selects the stemming of the query"() {
        assumeTrue(capabilities().contains(SearchCapability.LANGUAGE_OVERRIDE) && supportsStemming() && noStemmingQueryLanguage() != null)

        expect:
        // the entity language stems 'bakers' to the 'baker' of the description; a language without stemming keeps
        // the literal token, which no row holds, while a literal 'bread' still matches the title
        bookSearchRepository.search(SearchQuery.builder("bakers").build()).results()*.entity()*.title == ["Baking Bread"]
        bookSearchRepository.search(SearchQuery.builder("bakers").language(noStemmingQueryLanguage()).build()).results().isEmpty()
        bookSearchRepository.search(SearchQuery.builder("bread").language(noStemmingQueryLanguage()).build()).results()*.entity()*.title == ["Baking Bread"]
    }

    private boolean rejects(SearchQuery query) {
        try {
            bookSearchRepository.search(query)
            return false
        } catch (UnsupportedSearchFeatureException e) {
            return true
        }
    }

    void "query-time boosts weigh a field's matches"() {
        assumeTrue(capabilities().contains(SearchCapability.BOOST))

        when: "the title is boosted far above the description"
        def boosted = bookSearchRepository.search(SearchQuery.builder("programming").boost("title", 10).boost("description", 1).build())
        def plain = bookSearchRepository.search(SearchQuery.builder("programming").boost("title", 1).boost("description", 1).build())

        then:
        // 'Programming Kotlin' matches in the title only, so its score grows with the title boost
        def kotlinBoosted = boosted.results().find { it.entity().title == "Programming Kotlin" }
        def kotlinPlain = plain.results().find { it.entity().title == "Programming Kotlin" }
        kotlinBoosted.score().value() > kotlinPlain.score().value()
        boosted.results().size() == 2
    }

    void "query-time boosts weigh a field's matches with the native syntax"() {
        assumeTrue(capabilities().contains(SearchCapability.BOOST) && nativeProgrammingWithoutKotlinQuery() != null)

        when: "a one-word native query, valid in every store's syntax, boosts the title far above the description"
        def boosted = bookSearchRepository.search(SearchQuery.builder("programming").syntax(SearchSyntax.NATIVE).boost("title", 10).boost("description", 1).build())
        def plain = bookSearchRepository.search(SearchQuery.builder("programming").syntax(SearchSyntax.NATIVE).boost("title", 1).boost("description", 1).build())

        then:
        def kotlinBoosted = boosted.results().find { it.entity().title == "Programming Kotlin" }
        def kotlinPlain = plain.results().find { it.entity().title == "Programming Kotlin" }
        kotlinBoosted.score().value() > kotlinPlain.score().value()
        boosted.results().size() == 2
    }

    void "fuzzy matching tolerates a typo"() {
        assumeTrue(capabilities().contains(SearchCapability.FUZZY))

        expect:
        bookSearchRepository.search(SearchQuery.builder("kotln").fuzzy(1).build()).results()*.entity()*.title == ["Programming Kotlin"]
        bookSearchRepository.search(SearchQuery.builder("kotln").fuzzy(1).build()).results()[0].score().value() > 0
        // a negated term excludes; it is an exact token, as the Lucene stores do not stem fuzzy terms
        bookSearchRepository.search(SearchQuery.builder("kotln -kotlin").fuzzy(1).build()).results().isEmpty()
        bookSearchRepository.search(SearchQuery.builder("zzzzzz").fuzzy(1).build()).results().isEmpty()
    }

    void "the fuzziness sets the edit distance of a fuzzy match"() {
        assumeTrue(capabilities().contains(SearchCapability.FUZZINESS))

        expect:
        // 'kotlimm' is two edits away from 'kotlin'
        bookSearchRepository.search(SearchQuery.builder("kotlimm").fuzzy(2).build()).results()*.entity()*.title == ["Programming Kotlin"]
        bookSearchRepository.search(SearchQuery.builder("kotlimm").fuzzy(1).build()).results().isEmpty()
    }

    void "search with a SearchQuery highlights the matched terms of the requested fields"() {
        assumeTrue(capabilities().contains(SearchCapability.HIGHLIGHT))

        when:
        def results = bookSearchRepository.search(SearchQuery.builder("programming").highlight("title").build())

        then:
        results.results().size() == 2
        results.results().every { it.highlights().keySet() == ["title"] as Set }
        results.results().every { it.highlights()["title"].size() == 1 }
        results.results().every { it.highlights()["title"][0].contains("<em>Programming</em>") }
        results.results().every { !it.highlights()["title"][0].contains("<em>Rust</em>") }

        when:
        def both = bookSearchRepository.search(SearchQuery.builder("rust").highlight("title", "description").build())

        then:
        both.results()*.entity()*.title == ["The Rust Programming Language"]
        both.results()[0].highlights()["title"][0].contains("<em>Rust</em>")
        both.results()[0].highlights()["description"][0].contains("<em>Rust</em>")
        // the entity itself is untouched
        both.results()[0].entity().title == "The Rust Programming Language"

        when:
        def none = bookSearchRepository.search(SearchQuery.builder("programming").build())

        then:
        none.results().every { it.highlights().isEmpty() }
    }

    void "search with a SearchQuery rejects a vector when the store has no vector search"() {
        assumeTrue(!capabilities().contains(SearchCapability.VECTOR))

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").vector("title", Vector.of([1f, 0f, 0f] as float[])).build())

        then:
        thrown(UnsupportedSearchFeatureException)
    }

    void "search with a SearchQuery returns one highlighted fragment per field on every store"() {
        assumeTrue(capabilities().contains(SearchCapability.HIGHLIGHT))

        given: "a description matching the query in two sentences kept apart by filler"
        bookSearchRepository.save(newBook("Growing Spices",
                "Saffron crocus bulbs are planted in late summer. " +
                        "The middle of this text is filler about soil, water and light that keeps the sentences apart. " +
                        "Harvesting saffron threads by hand takes patience.", "Grower", 90))
        awaitIndexing()

        when:
        def results = bookSearchRepository.search(SearchQuery.builder("saffron").highlight("description").build())

        then:
        results.results()*.entity()*.title == ["Growing Spices"]
        results.results()[0].highlights()["description"].size() == 1
        results.results()[0].highlights()["description"][0].toLowerCase().contains("<em>saffron</em>")
    }

    void "a raw highlighted fragment is not HTML-escaped and the default one is"() {
        assumeTrue(capabilities().contains(SearchCapability.HIGHLIGHT))

        given:
        bookSearchRepository.save(newBook("Markup Notes", "Saffron at AT&T uses <b>bold</b> markup", "Writer", 10))
        awaitIndexing()

        when:
        def result = bookSearchRepository.search(SearchQuery.builder("saffron").highlight("description").build()).results()[0]
        def fragment = result.rawHighlights()["description"][0]
        def escaped = result.highlights()["description"][0]

        then: "the raw fragment is not HTML-escaped; PostgreSQL drops the markup of the text, the other stores keep it"
        fragment.contains("AT&T uses ")
        fragment.toLowerCase().contains("<em>saffron</em>")
        !fragment.contains("&amp;")
        !fragment.contains("&lt;")

        and: "the default fragment escapes the text and keeps only the match markers as tags"
        escaped.contains("AT&amp;T uses ")
        escaped.toLowerCase().contains("<em>saffron</em>")
        !escaped.contains("<b>")
    }

    void "search with a SearchQuery rejects highlighting when the store cannot highlight"() {
        assumeTrue(!capabilities().contains(SearchCapability.HIGHLIGHT))

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").highlight("title").build())

        then:
        thrown(UnsupportedSearchFeatureException)
    }

    void "cursored paging walks forward and backward"() {
        assumeTrue(supportsCursoredPaging())

        when:
        def first = bookSearchRepository.findAll(CursoredPageable.from(2, Sort.of(Sort.Order.asc("title"))))

        then:
        first.content*.title == ["Baking Bread", "Cooking with Coffee"]
        first.hasNext()

        when:
        def second = bookSearchRepository.findAll(first.nextPageable())

        then:
        second.content*.title == ["Java Concurrency in Practice", "Programming Kotlin"]

        when:
        def third = bookSearchRepository.findAll(second.nextPageable())

        then:
        third.content*.title == ["The Rust Programming Language"]

        when:
        def back = bookSearchRepository.findAll(third.previousPageable())

        then:
        back.content*.title == ["Java Concurrency in Practice", "Programming Kotlin"]
    }

    void "a Score parameter restricts the relevance score of a derived search method"() {
        assumeTrue(capabilities().contains(SearchCapability.MIN_SCORE))
        def repository = bookSearchRepository

        when:
        def all = repository.searchBySearch("programming", new Score(0d))
        def top = all.results()[0].score().value()

        then:
        all.results().size() == 2
        repository.searchBySearch("programming", new Score(top)).results()*.entity()*.title == ["The Rust Programming Language"]
        repository.searchBySearch("programming", new Score(top * 10 + 1)).results().isEmpty()
    }

    void "the @Language property selects the stemming of a row"() {
        assumeTrue(supportsStemming() && noStemmingLanguage() != null)
        def literal = newBook("Breads of the World", "Flatbreads and loaves", "Baker", 300)
        literal.language = noStemmingLanguage()
        bookSearchRepository.save(literal)
        awaitIndexing()

        expect:
        // the query keeps the entity language, so 'bread' and 'breads' both stem to the 'bread' of the english
        // rows, while the row indexed without stemming only holds the literal 'breads'
        bookSearchRepository.search("bread").results()*.entity()*.title == ["Baking Bread"]
        bookSearchRepository.search("breads").results()*.entity()*.title == ["Baking Bread"]
        // 'world' is left alone by the english stemmer, so the literal row matches it, but 'flatbreads' is stemmed
        // to 'flatbread' and no longer matches the literal token
        bookSearchRepository.search("world").results()*.entity()*.title == ["Breads of the World"]
        bookSearchRepository.search("flatbreads").results().isEmpty()
    }

    void "derived SearchFuzzy tolerates a typo"() {
        assumeTrue(capabilities().contains(SearchCapability.FUZZY))
        assumeTrue(!bookSearchRepository.respondsTo("findByTitleSearchFuzzy").isEmpty())

        expect:
        bookSearchRepository.findByTitleSearchFuzzy("kotln")*.title == ["Programming Kotlin"]
        bookSearchRepository.findByTitleSearchFuzzy("zzzzzz").isEmpty()
    }

    void "search handles metacharacters and injection-like payloads safely"() {
        when:
        def queries = [
                '"coffee" (bread)',
                '{java} [rust] : ; \\',
                'coffee OR -',
                "' OR '1'='1'",
                "' AND '1'='1'; --",
                '"unclosed phrase',
                '()'
        ]

        then:
        queries.each { q ->
            assert bookSearchRepository.search(q).results().size() >= 0
            assert bookSearchRepository.countHits(q) >= 0L
            assert bookSearchRepository.search(SearchQuery.of(q)).results().size() >= 0
            assert bookSearchRepository.countHits(SearchQuery.of(q)) >= 0L
        }
        bookSearchRepository.count() == 5L
    }

    void "updating or deleting an entity updates search visibility"() {
        given:
        def added = bookSearchRepository.save(newBook("Unique Quasar Notes", "Astronomical parallax observations", "Hubble", 210))
        awaitIndexing()

        expect:
        bookSearchRepository.countHits(SearchQuery.of("parallax")) == 1L
        bookSearchRepository.search("parallax").results()*.entity()*.title == ["Unique Quasar Notes"]

        when:
        added.description = "Nebula spectroscopy techniques"
        added = bookSearchRepository.update(added)
        awaitSearchVisibility {
            bookSearchRepository.countHits(SearchQuery.of("parallax")) == 0L &&
                    bookSearchRepository.countHits(SearchQuery.of("spectroscopy")) == 1L
        }

        then:
        bookSearchRepository.countHits(SearchQuery.of("parallax")) == 0L
        bookSearchRepository.countHits(SearchQuery.of("spectroscopy")) == 1L
        bookSearchRepository.search("spectroscopy").results()*.entity()*.title == ["Unique Quasar Notes"]

        when:
        bookSearchRepository.delete(added)
        awaitSearchVisibility {
            bookSearchRepository.countHits(SearchQuery.of("spectroscopy")) == 0L
        }

        then:
        bookSearchRepository.countHits(SearchQuery.of("spectroscopy")) == 0L
        bookSearchRepository.search("spectroscopy").results().isEmpty()
    }

    void "search validates invalid queries and options"() {
        expect:
        bookSearchRepository.search(SearchQuery.of("   ")).results().isEmpty()

        when:
        SearchQuery.builder("programming").fuzzy(-1).build()

        then:
        thrown(IllegalArgumentException)

        when:
        SearchQuery.builder("programming").minScore(-0.1d).build()

        then:
        thrown(IllegalArgumentException)

        when:
        SearchQuery.builder("programming").boost("title", 0d).build()

        then:
        thrown(IllegalArgumentException)

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").fields("nonexistent").build())

        then:
        thrown(IllegalArgumentException)

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").boost("nonexistent", 2d).build())

        then:
        thrown(IllegalArgumentException)
    }

    void "search rejects highlighting a field that does not exist"() {
        given:
        assumeTrue(capabilities().contains(SearchCapability.HIGHLIGHT), "the store does not highlight")

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").highlight("nonexistent").build())

        then:
        thrown(IllegalArgumentException)
    }

    void "search rejects the native syntax on a store without one"() {
        given:
        assumeTrue(nativeProgrammingWithoutKotlinQuery() == null, "the store supports the native syntax")

        when:
        bookSearchRepository.search(SearchQuery.builder("programming").syntax(SearchSyntax.NATIVE).build())

        then:
        thrown(UnsupportedOperationException)
    }
}
