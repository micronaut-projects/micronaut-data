package io.micronaut.data.search.elasticsearch

import groovy.transform.Memoized
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.model.Sort
import io.micronaut.data.model.search.SearchCapability
import io.micronaut.data.search.tck.AbstractTextSearchSpec
import io.micronaut.data.search.tck.entities.Book
import io.micronaut.data.search.tck.repositories.BookSearchRepository
import io.micronaut.test.support.TestPropertyProvider

class ElasticsearchTextSearchSpec extends AbstractTextSearchSpec implements TestPropertyProvider {

    @Override
    boolean breaksScoreTiesByIdentity() {
        // the store orders equal scores itself
        return false
    }

    @Override
    Map<String, String> getProperties() {
        return ElasticsearchTestContainer.properties()
    }

    @Memoized
    @Override
    BookSearchRepository getBookSearchRepository() {
        return context.getBean(ElasticsearchBookSearchRepository)
    }

    @Override
    String noStemmingLanguage() {
        // the analyzer is fixed per field in the index mapping
        return null
    }

    @Override
    String noStemmingQueryLanguage() {
        // the query is analysed with the built-in simple analyzer instead of the fields' english one
        return "simple"
    }

    @Override
    Set<SearchCapability> capabilities() {
        return EnumSet.of(SearchCapability.LANGUAGE_OVERRIDE, SearchCapability.PHRASE, SearchCapability.PREFIX, SearchCapability.FUZZY, SearchCapability.FIELD_SCOPE, SearchCapability.BOOST, SearchCapability.HIGHLIGHT, SearchCapability.MIN_SCORE, SearchCapability.VECTOR, SearchCapability.HYBRID, SearchCapability.FUZZINESS)
    }

    @Override
    String nativeProgrammingWithoutKotlinQuery() {
        return "programming AND NOT kotlin"
    }

    void "a hand-written mapping of an analysed field keeps the keyword sub-field of exact matches and sorts"() {
        given:
        def repository = context.getBean(TunedBookRepository)
        repository.saveAll(["Crème Brûlée", "Apple Pie", "Banana Bread"].collect { new TunedBook(title: it) })

        expect:
        repository.findByTitle("Crème Brûlée")*.title == ["Crème Brûlée"]
        repository.findByTitleGreaterThan("Apple Pie", Sort.of(Sort.Order.desc("title")))*.title == ["Crème Brûlée", "Banana Bread"]

        cleanup:
        repository.deleteAll()
    }

    void "live unversioned update and updateAll update existing docs without recreating deleted ones"() {
        given:
        def b1 = bookSearchRepository.save(new Book("Live Update One", "Desc 1", "Author A", 100))
        def b2 = bookSearchRepository.save(new Book("Live Update Two", "Desc 2", "Author B", 200))
        def missing = new Book("Missing Ghost", "Should not exist", "Nobody", 50)
        missing.id = UUID.randomUUID()

        when:
        b1.title = "Live Update One v2"
        def updatedOne = bookSearchRepository.update(b1)
        bookSearchRepository.update(missing)

        then:
        updatedOne.title == "Live Update One v2"
        bookSearchRepository.findById(b1.id).get().title == "Live Update One v2"
        !bookSearchRepository.findById(missing.id).present

        when:
        b1.title = "Live Batch One"
        b2.title = "Live Batch Two"
        bookSearchRepository.deleteById(b2.id)
        bookSearchRepository.updateAll([b1, b2])

        then:
        bookSearchRepository.findById(b1.id).get().title == "Live Batch One"
        !bookSearchRepository.findById(b2.id).present

        cleanup:
        bookSearchRepository.deleteById(b1.id)
    }

    void "live versioned update and updateAll reject stale and deleted documents without recreating them"() {
        given:
        def repository = context.getBean(VersionedBookRepository)
        def saved = repository.save(new VersionedBook("lv-1", "Original Title"))
        def initialVersion = saved.version
        def stale = new VersionedBook("lv-1", "Stale Update")
        stale.version = initialVersion

        when:
        saved.title = "Updated Title"
        def updated = repository.update(saved)

        then:
        updated.version == initialVersion + 1
        repository.findById("lv-1").get().title == "Updated Title"
        repository.findById("lv-1").get().version == updated.version

        when: "a stale update is sent"
        repository.update(stale)

        then:
        thrown(OptimisticLockException)
        repository.findById("lv-1").get().title == "Updated Title"

        when: "a document is updated in batch alongside another"
        def batchDoc = repository.save(new VersionedBook("lv-2", "Batch Doc"))
        def beforeBatchVersion = updated.version
        updated.title = "Batch Updated 1"
        batchDoc.title = "Batch Updated 2"
        def batchUpdated = repository.updateAll([updated, batchDoc]).toList()

        then:
        batchUpdated*.title == ["Batch Updated 1", "Batch Updated 2"]
        repository.findById("lv-1").get().version == beforeBatchVersion + 1

        when: "a deleted document is updated with its last version"
        def beforeDelete = repository.findById("lv-1").get()
        repository.delete(beforeDelete)
        beforeDelete.title = "Ghost Resurrection"
        repository.update(beforeDelete)

        then: "it fails with OptimisticLockException and does NOT recreate the deleted document"
        thrown(OptimisticLockException)
        !repository.findById("lv-1").present

        when: "updateAll includes a deleted document"
        def surviving = repository.findById("lv-2").get()
        surviving.title = "Surviving After Batch"
        beforeDelete.title = "Batch Ghost"
        repository.updateAll([surviving, beforeDelete])

        then:
        thrown(OptimisticLockException)
        !repository.findById("lv-1").present
        repository.findById("lv-2").get().title == "Surviving After Batch"

        cleanup:
        repository.deleteAll()
    }
}
