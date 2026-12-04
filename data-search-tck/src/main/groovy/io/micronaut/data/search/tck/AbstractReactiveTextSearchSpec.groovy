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
import io.micronaut.data.search.tck.entities.Book
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.search.SearchCapability
import io.micronaut.data.model.search.SearchQuery
import io.micronaut.data.runtime.search.SearchCapabilities
import io.micronaut.data.search.tck.repositories.AsyncBookSearchRepository
import io.micronaut.data.search.tck.repositories.ReactorBookSearchRepository

import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import static org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * The reactive full-text search test kit: a backend passes it by implementing
 * {@link ReactorBookSearchRepository}.
 */
abstract class AbstractReactiveTextSearchSpec extends Specification {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(properties)

    /**
     * @return The reactive repository under test, a {@link ReactorBookSearchRepository} or a repository
     * of an entity with the same properties as {@link Book}
     */
    abstract def getBookSearchRepository()

    /**
     * @return The async repository under test, an {@link AsyncBookSearchRepository} or a repository
     * of an entity with the same properties as {@link Book}
     */
    abstract def getAsyncBookSearchRepository()

    /**
     * Creates the entity the repository under test stores.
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

    void setup() {
        bookSearchRepository.deleteAll().block()
        bookSearchRepository.saveAll([
                newBook("The Rust Programming Language", "Learn systems programming with Rust", "Klabnik", 560),
                newBook("Programming Kotlin", "Kotlin for the JVM and beyond", "Subramaniam", 460),
                newBook("Java Concurrency in Practice", "Threads and locks for the Java programmer", "Goetz", 400),
                newBook("Cooking with Coffee", "Recipes and desserts made with coffee beans", "Bean", 120),
        ]).collectList().block()
        awaitIndexing()
    }

    void cleanup() {
        bookSearchRepository.deleteAll().block()
    }

    void "a reactive search returns the hits ordered by relevance"() {
        when:
        def results = bookSearchRepository.searchBySearch("programming").block()

        then:
        results.results().size() == 2
        results.results()*.entity()*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
        results.results().every { it.score().value() > 0 }
        results.results()[0].score().value() >= results.results()[1].score().value()
        bookSearchRepository.searchBySearch("nothingmatchesthis").block().results().isEmpty()
    }

    void "reactive finders and counts use the search keyword"() {
        expect:
        bookSearchRepository.findByTitleSearch("java").collectList().block()*.title == ["Java Concurrency in Practice"]
        bookSearchRepository.countBySearch("programming").block() == 2L
        bookSearchRepository.countBySearch("nothingmatchesthis").block() == 0L
    }

    void "reactive CRUD round trip"() {
        when:
        def saved = bookSearchRepository.save(newBook("Baking Bread", "Sourdough for the home baker", "Dough", 220)).block()
        awaitIndexing()

        then:
        saved.id != null
        bookSearchRepository.findById(saved.id).block().title == "Baking Bread"
        bookSearchRepository.count().block() == 5L

        when:
        saved.title = "Baking Sourdough"
        bookSearchRepository.update(saved).block()

        then:
        bookSearchRepository.findById(saved.id).block().title == "Baking Sourdough"

        when:
        bookSearchRepository.deleteById(saved.id).block()

        then:
        bookSearchRepository.findById(saved.id).blockOptional().isEmpty()
        bookSearchRepository.count().block() == 4L
    }

    void "the reactive SearchRepository searches, pages and counts"() {
        when:
        def results = bookSearchRepository.search("programming").block()

        then:
        results.results()*.entity()*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
        results.results()[0].score().value() >= results.results()[1].score().value()
        bookSearchRepository.search("programming", Pageable.from(0, 1)).block().results().size() == 1
        bookSearchRepository.countHits("programming").block() == 2L
        bookSearchRepository.countHits("nothingmatchesthis").block() == 0L

        when:
        def programmatic = bookSearchRepository.search(SearchQuery.builder("programming").fields("title").build()).block()

        then:
        programmatic.results()*.entity()*.title as Set == ["The Rust Programming Language", "Programming Kotlin"] as Set
        bookSearchRepository.countHits(SearchQuery.builder("programming").fields("title").build()).block() == 2L
        bookSearchRepository.countHits(SearchQuery.of("nothingmatchesthis")).block() == 0L
        bookSearchRepository.search(SearchQuery.of("nothingmatchesthis")).block().results().isEmpty()
        bookSearchRepository.search(SearchQuery.of("programming"), Pageable.from(0, 1)).block().results().size() == 1
    }

    void "the async SearchRepository searches and counts"() {
        expect:
        asyncBookSearchRepository.search("java").get(30, TimeUnit.SECONDS).results()*.entity()*.title == ["Java Concurrency in Practice"]
        asyncBookSearchRepository.search(SearchQuery.of("java")).get(30, TimeUnit.SECONDS).results().size() == 1
        asyncBookSearchRepository.search(SearchQuery.of("programming"), Pageable.from(0, 1)).get(30, TimeUnit.SECONDS).results().size() == 1
        asyncBookSearchRepository.countHits("programming").get(30, TimeUnit.SECONDS) == 2L
        asyncBookSearchRepository.countHits(SearchQuery.of("programming")).get(30, TimeUnit.SECONDS) == 2L
        asyncBookSearchRepository.countHits(SearchQuery.of("nothingmatchesthis")).get(30, TimeUnit.SECONDS) == 0L
    }

    void "reactive and async searches handle metacharacters safely"() {
        expect:
        ['"programming" (kotlin)', '{rust} [java] : ; \\', 'kotlin OR -', "' OR '1'='1'", "' AND '1'='1'; --"].every { q ->
            bookSearchRepository.search(SearchQuery.of(q)).block().results().size() >= 0 &&
                    bookSearchRepository.countHits(SearchQuery.of(q)).block() >= 0L &&
                    asyncBookSearchRepository.search(SearchQuery.of(q)).get(30, TimeUnit.SECONDS).results().size() >= 0 &&
                    asyncBookSearchRepository.countHits(SearchQuery.of(q)).get(30, TimeUnit.SECONDS) >= 0L
        }
    }

    void "reactive search returns escaped and raw highlights"() {
        assumeTrue(context.getBean(SearchCapabilities).supports(newBook("a", "b", "c", 1).getClass(), SearchCapability.HIGHLIGHT))

        given:
        bookSearchRepository.save(newBook("Markup Notes", "Saffron at AT&T uses <b>bold</b> markup", "Writer", 10)).block()
        awaitIndexing()

        when:
        def result = bookSearchRepository.search(SearchQuery.builder("saffron").highlight("description").build()).block().results()[0]
        def fragment = result.rawHighlights()["description"][0]
        def escaped = result.highlights()["description"][0]

        then:
        fragment.contains("AT&T uses ")
        fragment.toLowerCase().contains("<em>saffron</em>")
        !fragment.contains("&amp;")
        !fragment.contains("&lt;")
        escaped.contains("AT&amp;T uses ")
        escaped.toLowerCase().contains("<em>saffron</em>")
        !escaped.contains("<b>")
    }

    void "reactive update and delete update search visibility"() {
        given:
        def added = bookSearchRepository.save(newBook("Unique Quasar Notes", "Astronomical parallax observations", "Hubble", 210)).block()
        awaitIndexing()

        expect:
        bookSearchRepository.countHits(SearchQuery.of("parallax")).block() == 1L

        when:
        added.description = "Nebula spectroscopy techniques"
        added = bookSearchRepository.update(added).block()
        awaitSearchVisibility {
            bookSearchRepository.countHits(SearchQuery.of("parallax")).block() == 0L &&
                    bookSearchRepository.countHits(SearchQuery.of("spectroscopy")).block() == 1L
        }

        then:
        bookSearchRepository.countHits(SearchQuery.of("parallax")).block() == 0L
        bookSearchRepository.countHits(SearchQuery.of("spectroscopy")).block() == 1L

        when:
        bookSearchRepository.delete(added).block()
        awaitSearchVisibility {
            bookSearchRepository.countHits(SearchQuery.of("spectroscopy")).block() == 0L
        }

        then:
        bookSearchRepository.countHits(SearchQuery.of("spectroscopy")).block() == 0L
    }

    void "reactive and async invalid search options fail with error signals"() {
        when:
        bookSearchRepository.search(SearchQuery.builder("programming").fields("nonexistent").build()).block()

        then:
        thrown(IllegalArgumentException)

        when:
        asyncBookSearchRepository.search(SearchQuery.builder("programming").fields("nonexistent").build()).get(30, TimeUnit.SECONDS)

        then:
        def e = thrown(ExecutionException)
        e.cause instanceof IllegalArgumentException
    }
}
