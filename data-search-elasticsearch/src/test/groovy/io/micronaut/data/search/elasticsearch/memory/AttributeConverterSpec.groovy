package io.micronaut.data.search.elasticsearch.memory

import io.micronaut.context.annotation.Property
import io.micronaut.data.search.elasticsearch.convert.Amount
import io.micronaut.data.search.elasticsearch.convert.Invoice
import io.micronaut.data.search.elasticsearch.convert.InvoiceRepository
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

/**
 * A property with an attribute converter is stored in its persisted form and read back through the converter,
 * the form the bound values of its queries already take.
 */
@MicronautTest(transactional = false)
@Property(name = "spec.name", value = "DocumentSearchOperationsSpec")
@Property(name = "micronaut.data.search.index-prefix", value = "test_")
class AttributeConverterSpec extends Specification {

    @Inject
    InMemorySearchTransport transport

    @Inject
    InvoiceRepository invoices

    void setup() {
        transport.clear()
    }

    void "a converted property is written in its persisted form and read back as the entity value"() {
        when:
        invoices.save(new Invoice("i1", new Amount(1250)))

        then: "the document holds the persisted form"
        transport.indexes["test_invoices"]["i1"].total == "cents:1250"

        and: "reading converts it back"
        invoices.findById("i1").get().total() == new Amount(1250)
        invoices.findAll().toList() == [new Invoice("i1", new Amount(1250))]

        when: "a query binds the persisted form"
        invoices.findByTotal(new Amount(1250))

        then:
        transport.lastBody().contains('"cents:1250"')
    }
}
