package io.micronaut.data.model.runtime.convert

import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.model.search.SearchCapability
import io.micronaut.data.model.search.UnsupportedSearchFeatureException
import spock.lang.Specification
import spock.lang.Unroll

class MongoTextSearchConverterSpec extends Specification {

    @Unroll
    void "renders '#query' as #mode"() {
        expect:
        MongoTextSearchConverter.render(query, mode) == expected

        where:
        query                      | mode             | expected
        "coffee"                   | MatchMode.ANY    | 'coffee'
        "bake coffee -cake"        | MatchMode.ANY    | 'bake coffee -cake'
        '"ken burns" baseball'     | MatchMode.ANY    | '"ken burns" baseball'
        'tea OR coffee'            | MatchMode.ANY    | 'tea coffee'
        'tea -decaf OR coffee -Decaf' | MatchMode.ANY | 'tea -decaf coffee -Decaf'
        'coffee OR -tea'           | MatchMode.ANY    | 'coffee'
        'ab"cd tea'                | MatchMode.ANY    | 'abcd tea'
        'tea -ab"cd'               | MatchMode.ANY    | 'tea -abcd'
        'ab"cd tea'                | MatchMode.ALL    | '"abcd" "tea"'
        "bake coffee -cake"        | MatchMode.ALL    | '"bake" "coffee" -"cake"'
        '"ken burns" baseball'     | MatchMode.ALL    | '"ken burns" "baseball"'
        "the fat rats"             | MatchMode.PHRASE | '"the fat rats"'
        '"quoted"'                 | MatchMode.PHRASE | '"quoted"'
        ""                         | MatchMode.ANY    | ''
        null                       | MatchMode.ALL    | ''
    }

    void "OR cannot be combined with SearchAll"() {
        when:
        MongoTextSearchConverter.render("tea OR coffee", MatchMode.ALL)

        then:
        def e = thrown(UnsupportedSearchFeatureException)
        e.capability == null
        e.message.contains('SearchAll')
    }

    void "OR alternatives the text index cannot express are rejected instead of widening an exclusion: #query"() {
        when: "flattened, the exclusion of one alternative would apply to all, or one alternative's phrase would be required by all"
        MongoTextSearchConverter.render(query, MatchMode.ANY)

        then:
        def e = thrown(UnsupportedSearchFeatureException)
        e.capability == null

        where:
        query << ['coffee -cake OR tea', 'tea OR coffee -decaf', 'a -x OR b -y', '"ken burns" OR baseball']
    }

    void "prefix and fuzzy searches are rejected with the missing capability: #mode"() {
        when:
        MongoTextSearchConverter.render("coffee", mode)

        then:
        def e = thrown(UnsupportedSearchFeatureException)
        e.capability == capability

        when:
        MongoTextSearchConverter.converterFor(mode)

        then:
        e = thrown(UnsupportedSearchFeatureException)
        e.capability == capability

        where:
        mode             | capability
        MatchMode.PREFIX | SearchCapability.PREFIX
        MatchMode.FUZZY  | SearchCapability.FUZZY
    }

    void "converters exist per supported mode"() {
        expect:
        MongoTextSearchConverter.converterFor(MatchMode.ANY) == MongoTextSearchConverter.Any.name
        MongoTextSearchConverter.converterFor(MatchMode.ALL) == MongoTextSearchConverter.All.name
        MongoTextSearchConverter.converterFor(MatchMode.PHRASE) == MongoTextSearchConverter.Phrase.name

        when:
        MongoTextSearchConverter.converterFor(MatchMode.PREFIX)

        then:
        thrown(UnsupportedSearchFeatureException)
    }
}
