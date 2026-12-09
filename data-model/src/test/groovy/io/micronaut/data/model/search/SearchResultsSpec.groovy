package io.micronaut.data.model.search

import io.micronaut.data.model.vector.search.Score
import spock.lang.Specification

class SearchResultsSpec extends Specification {

    void "search results are immutable and iterable"() {
        given:
        def result = SearchResult.of("book", new Score(0.25d))
        def source = [result]

        when:
        def results = SearchResults.of(source)
        source.clear()

        then:
        results.results() == [result]
        results.iterator().toList() == [result]
        !results.isEmpty()
        results.size() == 1
        SearchResults.empty().isEmpty()
        SearchResults.empty().size() == 0
        results.toString() == "SearchResults[results=[" +
                "SearchResult[entity=book, score=Score[value=0.25], similarity=null, rawHighlights={}]], totalHits=1]"
    }

    void "the total hits take part in equality and are at least the number of results"() {
        given:
        def result = SearchResult.of("book", new Score(0.25d))

        expect:
        SearchResults.of([result], 5) == SearchResults.of([result], 5)
        SearchResults.of([result], 5).hashCode() == SearchResults.of([result], 5).hashCode()
        SearchResults.of([result], 5) != SearchResults.of([result], 6)
        SearchResults.of([result], 5).toString().endsWith("totalHits=5]")

        and: "a count taken before rows were deleted cannot be below the page"
        SearchResults.of([result, result], 1).totalHits() == 2
        SearchResults.of([result], 0) == SearchResults.of([result])
    }

    void "a negative total is rejected"() {
        when:
        SearchResults.of([], -1)

        then:
        thrown(IllegalArgumentException)
    }

    void "the highlights keep their order and cannot be changed through the source"() {
        given:
        def fragments = ["<em>a</em>"]
        def source = new LinkedHashMap<String, List<String>>()
        ["z", "y", "x", "w", "v", "u", "t", "s", "r", "q", "p"].each { source.put(it, fragments) }
        def result = SearchResult.of("e", new Score(1d), source)

        when:
        fragments.add("<em>b</em>")
        source.clear()

        then:
        result.rawHighlights().keySet().toList() == ["z", "y", "x", "w", "v", "u", "t", "s", "r", "q", "p"]
        result.rawHighlights().z == ["<em>a</em>"]
        result.highlights().keySet().toList() == result.rawHighlights().keySet().toList()

        when:
        result.rawHighlights().z.add("x")

        then:
        thrown(UnsupportedOperationException)

        when:
        result.rawHighlights().put("o", [])

        then:
        thrown(UnsupportedOperationException)
    }

    void "search results expose total hits and max score"() {
        given:
        def low = SearchResult.of("a", new Score(0.1d))
        def high = SearchResult.of("b", new Score(0.9d), [title: ["<b>b</b>"]])

        expect:
        SearchResults.of([low, high]).totalHits() == 2
        SearchResults.of([low, high], 40).totalHits() == 40
        SearchResults.of([low, high]).maxScore() == new Score(0.9d)
        SearchResults.of([]).maxScore() == null
        high.rawHighlights() == [title: ["<b>b</b>"]]
        low.highlights().isEmpty()
    }

    void "search results reject null input"() {
        when:
        SearchResults.of(null)

        then:
        thrown(NullPointerException)
    }

    void "escaped highlights keep only the match markers as tags"() {
        given:
        def result = SearchResult.of("e", new Score(1d), [title: ['<script>alert("x")</script> & <em>coffee</em>\'s']])

        expect:
        result.highlights() == [title: ['&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; <em>coffee</em>&#39;s']]
        result.rawHighlights().title[0].startsWith('<script>')
        SearchResult.of("e", new Score(1d)).highlights().isEmpty()
    }
}
