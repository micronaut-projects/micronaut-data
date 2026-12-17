package io.micronaut.data.graph.tck

import io.micronaut.context.BeanContext
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.graph.annotation.Direction
import io.micronaut.data.graph.model.criteria.GraphCriteria
import io.micronaut.data.graph.tck.entities.Article
import io.micronaut.data.graph.tck.entities.Movie
import io.micronaut.data.graph.tck.entities.Person
import io.micronaut.data.graph.tck.entities.Role
import io.micronaut.data.graph.tck.repositories.ReactiveArticleRepository
import io.micronaut.data.graph.tck.repositories.ReactiveMovieRepository
import io.micronaut.data.graph.tck.repositories.ReactiveMovieSpecificationRepository
import io.micronaut.data.graph.tck.repositories.ReactivePersonQueryRepository
import io.micronaut.data.graph.tck.repositories.ReactivePersonRepository
import io.micronaut.data.model.Limit
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.data.repository.jpa.criteria.DeleteSpecification
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import io.micronaut.data.repository.jpa.criteria.UpdateSpecification
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.reactive.ReactorReactiveTransactionOperations
import jakarta.inject.Inject
import reactor.core.publisher.Mono
import spock.lang.Requires
import spock.lang.Specification

/**
 * Shared reactive TCK specification covering reactive graph repository operations across backends.
 */
abstract class AbstractReactiveGraphRepositorySpec extends Specification {

    @Inject
    ReactiveMovieRepository movieRepository

    @Inject
    ReactivePersonRepository personRepository

    @Inject
    BeanContext beanContext

    @Inject
    ReactorReactiveTransactionOperations<?> transactionOperations

    ReactiveArticleRepository getArticleRepository() {
        beanContext.findBean(ReactiveArticleRepository).orElse(null)
    }

    ReactiveMovieSpecificationRepository getMovieSpecificationRepository() {
        beanContext.findBean(ReactiveMovieSpecificationRepository).orElse(null)
    }

    boolean supportsRelationshipWrites() {
        true
    }

    boolean supportsRelationshipFinders() {
        true
    }

    boolean supportsRelationshipReads() {
        true
    }

    boolean supportsPaths() {
        true
    }

    boolean supportsPathResults() {
        true
    }

    boolean supportsConnectedCriteria() {
        true
    }

    protected Movie saveMovie(Movie movie) {
        movieRepository.save(movie).block()
    }

    /**
     * Waits until a read-only transaction can read the tables of the graph. Does nothing by default.
     */
    protected void awaitReadOnlySnapshot() {
    }

    protected Person savePerson(Person person) {
        personRepository.save(person).block()
    }

    void setup() {
        clearGraph()
    }

    void cleanup() {
        clearGraph()
    }

    protected void clearGraph() {
        movieRepository.deleteAll().block()
        personRepository.deleteAll().block()
        articleRepository?.deleteAll()?.block()
    }

    protected void saveMovies() {
        def keanu = new Person("Keanu Reeves", 1964)
        def carrie = new Person("Carrie-Anne Moss", 1967)
        def lana = new Person("Lana Wachowski", 1965)

        def matrix = new Movie("The Matrix", "Welcome to the Real World", 1999)
        matrix.roles = [new Role(["Neo"], keanu), new Role(["Trinity"], carrie)]
        matrix.directors = [lana]

        def reloaded = new Movie("The Matrix Reloaded", "Free your mind", 2003)
        reloaded.roles = [new Role(["Neo"], keanu), new Role(["Trinity"], carrie)]
        reloaded.directors = [lana]

        def speed = new Movie("Speed", "Get ready for rush hour", 1994)
        speed.roles = [new Role(["Jack Traven"], keanu)]

        saveMovie(matrix)
        saveMovie(reloaded)
        saveMovie(speed)
    }

    private static PredicateSpecification<Movie> releasedAfter(int year) {
        return { root, cb -> cb.greaterThan(root.get("released"), year) } as PredicateSpecification<Movie>
    }

    void "reactive save, find, update, exists and delete round trip a node"() {
        when:
        def saved = saveMovie(new Movie("Inception", "Dream within a dream", 2010))

        then:
        saved.title == "Inception"
        movieRepository.existsById("Inception").block()
        movieRepository.count().block() == 1L

        when:
        def loaded = movieRepository.findById("Inception").block()

        then:
        loaded != null
        loaded.released == 2010
        loaded.description == "Dream within a dream"

        when:
        loaded.votes = 42L
        def updated = movieRepository.update(loaded).block()

        then:
        updated.votes == 42L
        movieRepository.findById("Inception").block().votes == 42L

        when:
        def deleted = movieRepository.delete(updated).block()

        then:
        deleted >= 0L
        !movieRepository.existsById("Inception").block()
        movieRepository.findById("Inception").blockOptional().empty
    }

    void "empty batch saveAll, updateAll and deleteAll are no-ops"() {
        expect:
        movieRepository.saveAll([]).collectList().block() == []
        movieRepository.updateAll([]).collectList().block() == []
        movieRepository.deleteAll([]).block() == 0L
        movieRepository.count().block() == 0L
    }

    void "batched deleteAll deletes only supplied nodes"() {
        given:
        def m1 = saveMovie(new Movie("Matrix 1", "One", 1999))
        def m2 = saveMovie(new Movie("Matrix 2", "Two", 2003))
        def m3 = saveMovie(new Movie("Matrix 3", "Three", 2003))

        when:
        movieRepository.deleteAll([m1, m2]).block()

        then:
        movieRepository.count().block() == 1L
        !movieRepository.existsById("Matrix 1").block()
        !movieRepository.existsById("Matrix 2").block()
        movieRepository.existsById(m3.title).block()
    }

    void "reactive finders, projections, aggregates and bulk updates work"() {
        given:
        saveMovies()

        expect:
        movieRepository.findByReleasedGreaterThanOrderByReleased(1995).collectList().block()*.title == ["The Matrix", "The Matrix Reloaded"]
        movieRepository.findByTitleContainsIgnoreCase("matrix").collectList().block()*.title.sort() == ["The Matrix", "The Matrix Reloaded"]
        movieRepository.countByReleasedLessThan(2000).block() == 2L
        movieRepository.existsByTitle("Speed").block()
        !movieRepository.existsByTitle("Jaws").block()
        movieRepository.findTitleByReleasedGreaterThanOrderByTitle(1995).collectList().block() == ["The Matrix", "The Matrix Reloaded"]
        movieRepository.findMaxReleased().block() == 2003
        movieRepository.findByReleasedBetweenOrderByReleased(1990, 2000).collectList().block()*.title == ["Speed", "The Matrix"]

        when:
        movieRepository.updateReleased("Speed", 1995).block()

        then:
        movieRepository.findById("Speed").block().released == 1995

        when:
        def deleted = movieRepository.deleteByReleasedLessThan(2000).block()

        then:
        deleted == 2L
        movieRepository.findAll().collectList().block()*.title == ["The Matrix Reloaded"]
    }

    void "reactive pageable query returns content and total count in one page"() {
        given:
        saveMovies()

        when:
        def page = movieRepository.findByReleasedGreaterThan(1990, Pageable.from(0, 2, Sort.of(Sort.Order.asc("released")))).block()

        then:
        page.content*.title == ["Speed", "The Matrix"]
        page.totalSize == 3L
        movieRepository.findAll(Sort.of(Sort.Order.desc("released"))).collectList().block()*.title == ["The Matrix Reloaded", "The Matrix", "Speed"]

        when:
        def secondPage = movieRepository.findAll(Pageable.from(1, 2, Sort.of(Sort.Order.asc("released")))).block()

        then:
        secondPage.content*.title == ["The Matrix Reloaded"]
        secondPage.totalSize == 3L
    }

    void "async CompletableFuture query returns expected count"() {
        given:
        saveMovies()

        expect:
        movieRepository.countByReleasedGreaterThan(1995).get() == 2L
    }

    @Requires({ instance.supportsRelationshipFinders() })
    void "reactive relationship finders traverse and inspect relationships"() {
        given:
        saveMovies()

        expect:
        movieRepository.findByDirectorsName("Lana Wachowski").collectList().block()*.title.sort() == ["The Matrix", "The Matrix Reloaded"]
        movieRepository.findByRolesPersonName("Carrie-Anne Moss").collectList().block()*.title.sort() == ["The Matrix", "The Matrix Reloaded"]
        movieRepository.existsRelationshipByDirectorsBetweenTitleAndName("The Matrix", "Lana Wachowski").block()
        !movieRepository.existsRelationshipByDirectorsBetweenTitleAndName("Speed", "Lana Wachowski").block()
        movieRepository.countRelationshipsByDirectors().block() == 2L
        movieRepository.countRelationshipsByDirectors(Direction.INCOMING).block() == 2L

        when:
        def relationships = movieRepository.findRelationshipsByDirectorsBetweenTitleAndName("The Matrix", "Lana Wachowski", Direction.INCOMING).collectList().block()

        then:
        relationships.size() == 1
        relationships[0].type() == "DIRECTED"
    }

    @Requires({ instance.supportsRelationshipWrites() && instance.supportsPaths() })
    void "reactive path finders traverse mentor chains"() {
        given:
        def barbara = new Person("Barbara Liskov", 1939)
        def grace = new Person("Grace Hopper", 1906)
        grace.mentor = barbara
        def ada = new Person("Ada Lovelace", 1815)
        ada.mentor = grace
        savePerson(ada)

        expect:
        personRepository.existsPathByMentorBetweenName("Ada Lovelace", "Barbara Liskov").block()
        personRepository.hasPathByMentorBetweenName("Barbara Liskov", "Ada Lovelace").block()
        personRepository.countPathsByMentorBetweenName("Ada Lovelace", "Barbara Liskov", Direction.OUTGOING).block() == 1L
        !supportsPathResults() || !(personRepository instanceof ReactivePersonQueryRepository) ||
            ((ReactivePersonQueryRepository) personRepository).findShortestPathByMentorBetweenName("Ada Lovelace", "Barbara Liskov").block().length() == 2
        personRepository.findRelationshipsByMentorBetweenName("Ada Lovelace", "Grace Hopper", Direction.OUTGOING).collectList().block().size() == 1
    }

    @Requires({ instance.articleRepository != null })
    void "reactive optimistic locking increments @Version and rejects stale updates"() {
        given:
        def saved = articleRepository.save(new Article("reactive-graphs", "Reactive Graphs")).block()

        expect:
        saved.version == 0L

        when:
        def first = articleRepository.findById("reactive-graphs").block()
        def stale = articleRepository.findById("reactive-graphs").block()
        first.title = "Updated"
        def updated = articleRepository.update(first).block()

        then:
        updated.version == 1L

        when:
        stale.title = "Stale"
        articleRepository.update(stale).block()

        then:
        thrown(OptimisticLockException)
    }

    @Requires({ instance.movieSpecificationRepository != null })
    void "reactive criteria specifications query, page, update and delete"() {
        given:
        saveMovies()
        def specs = movieSpecificationRepository

        expect:
        specs.findAll(releasedAfter(1995)).collectList().block()*.title.sort() == ["The Matrix", "The Matrix Reloaded"]
        specs.findAll(releasedAfter(1995), Sort.of(Sort.Order.desc("released"))).collectList().block()*.title == ["The Matrix Reloaded", "The Matrix"]
        specs.findOne({ root, cb -> cb.equal(root.get("title"), "Speed") } as PredicateSpecification<Movie>).block().released == 1994
        specs.count(releasedAfter(1995)).block() == 2L
        specs.exists(releasedAfter(2000)).block()
        specs.findAll(releasedAfter(1990), Limit.of(2, 0)).collectList().block().size() == 2

        when:
        def page = specs.findAll(releasedAfter(1990), Pageable.from(0, 2, Sort.of(Sort.Order.asc("released")))).block()

        then:
        page.content*.title == ["Speed", "The Matrix"]
        page.totalSize == 3L

        when:
        def updated = specs.updateAll({ root, query, cb ->
            query.set("votes", 10L)
            cb.greaterThan(root.get("released"), 1995)
        } as UpdateSpecification<Movie>).block()

        then:
        updated == 2L
        movieRepository.findById("The Matrix").block().votes == 10L

        when:
        def deleted = specs.deleteAll({ root, query, cb ->
            cb.lessThan(root.get("released"), 2000)
        } as DeleteSpecification<Movie>).block()

        then:
        deleted == 2L
        movieRepository.findAll().collectList().block()*.title == ["The Matrix Reloaded"]
    }

    @Requires({ instance.movieSpecificationRepository != null && instance.supportsRelationshipWrites() && instance.supportsConnectedCriteria() })
    void "reactive graph criteria follow connected relationships"() {
        given:
        saveMovies()

        expect:
        movieSpecificationRepository.findAll({ root, cb ->
            GraphCriteria.connected(root, Movie, cb.literal("Speed"), 2)
        } as PredicateSpecification<Movie>).collectList().block()*.title.sort() == ["The Matrix", "The Matrix Reloaded"]
    }

    void "reactive transaction rollback discards writes and commit persists writes"() {
        when:
        transactionOperations.withTransactionMono { status ->
            movieRepository.save(new Movie("Johnny Mnemonic", "The hottest data on earth", 1995))
                .doOnNext { status.setRollbackOnly() }
        }.block()

        then:
        !movieRepository.existsById("Johnny Mnemonic").block()

        when:
        transactionOperations.withTransactionMono { status ->
            movieRepository.save(new Movie("John Wick", "Don't set him off", 2014))
        }.block()

        then:
        movieRepository.existsById("John Wick").block()
    }

    void "reactive read-only transaction reads committed nodes"() {
        given:
        saveMovie(new Movie("Arrival", "First contact", 2016))
        awaitReadOnlySnapshot()

        when:
        def found = transactionOperations.withTransactionMono(TransactionDefinition.READ_ONLY) { status ->
            Mono.from(movieRepository.findById("Arrival"))
        }.block()

        then:
        found != null
        found.title == "Arrival"
    }
}
