package io.micronaut.data.spring.runtime

import org.springframework.data.domain.Sort
import spock.lang.Specification

class PageDelegateSortSpec extends Specification {

    void "a sort delegate equals and hashes like the Spring sort of the same orders"() {
        given:
            def micronautSort = io.micronaut.data.model.Sort.of(
                io.micronaut.data.model.Sort.Order.asc("name"),
                io.micronaut.data.model.Sort.Order.desc("age"))
            def spring = Sort.by(Sort.Order.asc("name"), Sort.Order.desc("age"))

        when:
            def delegate = PageDelegate.toSort(micronautSort)

        then:
            delegate instanceof PageDelegate.SortDelegate
            delegate == spring
            spring == delegate
            delegate.hashCode() == spring.hashCode()
            delegate.hashCode() == delegate.toList().hashCode()
    }
}
