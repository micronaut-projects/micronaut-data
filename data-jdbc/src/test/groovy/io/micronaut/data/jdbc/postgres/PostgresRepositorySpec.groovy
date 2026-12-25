/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.jdbc.postgres

import groovy.transform.Memoized
import io.micronaut.data.model.Sort
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Book
import io.micronaut.data.tck.entities.Owner
import io.micronaut.data.tck.repositories.*
import io.micronaut.data.tck.tests.AbstractRepositorySpec

import java.time.LocalDateTime
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class PostgresRepositorySpec extends AbstractRepositorySpec implements PostgresTestPropertyProvider {

    @Memoized
    @Override
    PersonRepository getPersonRepository() {
        return context.getBean(PostgresPersonRepository)
    }

    @Memoized
    @Override
    PostgresBookRepository getBookRepository() {
        return context.getBean(PostgresBookRepository)
    }

    @Memoized
    @Override
    GenreRepository getGenreRepository() {
        return context.getBean(PostgresGenreRepository)
    }

    @Memoized
    @Override
    PostgresAuthorRepository getAuthorRepository() {
        return context.getBean(PostgresAuthorRepository)
    }

    @Memoized
    @Override
    CompanyRepository getCompanyRepository() {
        return context.getBean(PostgresCompanyRepository)
    }

    @Memoized
    @Override
    BookDtoRepository getBookDtoRepository() {
        return context.getBean(PostgresBookDtoRepository)
    }

    @Memoized
    @Override
    CountryRepository getCountryRepository() {
        return context.getBean(PostgresCountryRepository)
    }

    @Memoized
    @Override
    CityRepository getCityRepository() {
        return context.getBean(PostgresCityRepository)
    }

    @Memoized
    @Override
    RegionRepository getRegionRepository() {
        return context.getBean(PostgresRegionRepository)
    }

    @Memoized
    @Override
    NoseRepository getNoseRepository() {
        return context.getBean(PostgresNoseRepository)
    }

    @Memoized
    @Override
    FaceRepository getFaceRepository() {
        return context.getBean(PostgresFaceRepository)
    }

    @Memoized
    @Override
    CountryRegionCityRepository getCountryRegionCityRepository() {
        return context.getBean(PostgresCountryRegionCityRepository)
    }

    @Memoized
    @Override
    UserRoleRepository getUserRoleRepository() {
        return context.getBean(PostgresUserRoleRepository)
    }

    @Memoized
    @Override
    RoleRepository getRoleRepository() {
        return context.getBean(PostgresRoleRepository)
    }

    @Memoized
    @Override
    io.micronaut.data.tck.repositories.UserRepository getUserRepository() {
        return context.getBean(PostgresUserRepository)
    }

    @Memoized
    @Override
    MealRepository getMealRepository() {
        return context.getBean(PostgresMealRepository)
    }

    @Memoized
    @Override
    FoodRepository getFoodRepository() {
        return context.getBean(PostgresFoodRepository)
    }

    @Memoized
    @Override
    StudentRepository getStudentRepository() {
        return context.getBean(PostgresStudentRepository)
    }

    @Memoized
    @Override
    CarRepository getCarRepository() {
        return context.getBean(PostgresCarRepository)
    }

    @Memoized
    @Override
    BasicTypesRepository getBasicTypeRepository() {
        return context.getBean(PostgresBasicTypesRepository)
    }

    @Memoized
    @Override
    TimezoneBasicTypesRepository getTimezoneBasicTypeRepository() {
        return context.getBean(PostgresTimezoneBasicTypesRepository)
    }

    @Memoized
    @Override
    PageRepository getPageRepository() {
        return context.getBean(PostgresPageRepository)
    }

    @Memoized
    PostgresDtoTestService getDtoTestService() {
        context.getBean(PostgresDtoTestService)
    }

    @Memoized
    @Override
    EntityWithIdClassRepository getEntityWithIdClassRepository() {
        return context.getBean(PostgresEntityWithIdClassRepository)
    }

    @Memoized
    @Override
    EntityWithIdClass2Repository getEntityWithIdClass2Repository() {
        return context.getBean(PostgresEntityWithIdClass2Repository)
    }

    @Memoized
    @Override
    ExampleEntityRepository getExampleEntityRepository() {
        return context.getBean(PostgresExampleEntityRepository)
    }

    @Memoized
    @Override
    IntervalRepository getIntervalRepository() {
        return context.getBean(PostgresIntervalRepository)
    }

    @Memoized
    PostgresOwnerRepository getOwnerRepository() {
        return context.getBean(PostgresOwnerRepository)
    }

    @Memoized
    @Override
    boolean isSupportsArrays() {
        return true
    }

    void "test async methods returning what they insert, update and delete"() {
        given:
            context.getBean(PostgresAssignedIdReturningRepository).deleteAll()
            def repository = context.getBean(PostgresAsyncReturningRepository)
            def entities = [new AssignedIdReturningEntity(2L, "Two"), new AssignedIdReturningEntity(3L, "Three")]

        when:
            def inserted = repository.insertReturning(new AssignedIdReturningEntity(1L, "One")).get()
            def insertedAll = repository.insertReturning(entities).toCompletableFuture().get()

        then:
            inserted.id == 1L
            inserted.title == "One"
            insertedAll*.title == ["Two", "Three"]

        when:
            inserted.title = "Uno"
            insertedAll.each { it.title += " updated" }
            def updated = repository.updateReturning(inserted).toCompletableFuture().get()
            def updatedAll = repository.updateReturning(insertedAll).get()

        then:
            updated.title == "Uno"
            updatedAll*.title as Set == ["Two updated", "Three updated"] as Set
            repository.updateByIdReturningTitle(1L, "Eins").get() == "Eins"
            repository.updateByIdReturningTitle(100L, "None").get() == null

        when:
            def deleted = repository.deleteReturning(new AssignedIdReturningEntity(1L, "Eins")).toCompletableFuture().get()
            def deletedAll = repository.deleteReturning(updatedAll).toCompletableFuture().get()

        then:
            deleted.id == 1L
            deletedAll*.id as Set == [2L, 3L] as Set
            context.getBean(PostgresAssignedIdReturningRepository).count() == 0

        and:
            repository.add1(123).toCompletableFuture().get() == 124
    }

    void "test reactive methods returning what they insert, update and delete"() {
        given:
            context.getBean(PostgresAssignedIdReturningRepository).deleteAll()
            def repository = context.getBean(PostgresReactiveReturningRepository)
            def entities = [new AssignedIdReturningEntity(2L, "Two"), new AssignedIdReturningEntity(3L, "Three")]

        when:
            def inserted = repository.insertReturning(new AssignedIdReturningEntity(1L, "One")).block()
            def insertedAll = repository.insertReturning(entities).collectList().block()

        then:
            inserted.id == 1L
            insertedAll*.title == ["Two", "Three"]

        when:
            inserted.title = "Uno"
            insertedAll.each { it.title += " updated" }
            def updated = repository.updateReturning(inserted).block()
            def updatedAll = repository.updateReturning(insertedAll).collectList().block()

        then:
            updated.title == "Uno"
            updatedAll*.title as Set == ["Two updated", "Three updated"] as Set

        and: "a null column is no item"
            repository.updateReturningTitleOrNull(1L, "Eins").block() == "Eins"
            repository.updateReturningTitleOrNull(1L, "none").block() == null

        when:
            def deleted = repository.deleteReturning(new AssignedIdReturningEntity(1L, "none")).block()
            def deletedAll = repository.deleteReturning(updatedAll).collectList().block()

        then:
            deleted.id == 1L
            deletedAll*.id as Set == [2L, 3L] as Set
            context.getBean(PostgresAssignedIdReturningRepository).count() == 0

        and:
            repository.add1(123).block() == 124
    }

    void "test a listener can veto the update and the removal of an entity that async and reactive methods return"() {
        given:
            def rows = context.getBean(PostgresAssignedIdReturningRepository)
            rows.deleteAll()
            rows.insertReturning(new AssignedIdReturningEntity(1L, "One"))
            def vetoed = new AssignedIdReturningEntity(1L, VetoingReturningEntityListener.VETOED)
            def async = context.getBean(PostgresAsyncReturningRepository)
            def reactive = context.getBean(PostgresReactiveReturningRepository)
            def mixed = context.getBean(PostgresAsyncMixedReturningRepository)

        when:
            def returned = [
                rows.updateReturning(vetoed),
                async.updateReturning(vetoed).toCompletableFuture().get(),
                reactive.updateReturning(vetoed).block(),
                mixed.updateReturning(vetoed).toCompletableFuture().get().first()
            ]

        then: "each gives the entity back that it was given"
            returned.every { it.is(vetoed) }
            rows.findById(1L).get().title == "One"

        when:
            async.deleteReturning(vetoed).toCompletableFuture().get()
            async.deleteReturning([vetoed]).toCompletableFuture().get()
            mixed.deleteReturning(vetoed).toCompletableFuture().get()
            mixed.deleteReturning([vetoed]).toCompletableFuture().get()
            reactive.deleteReturning(vetoed).block()
            reactive.deleteReturning([vetoed]).collectList().block()

        then:
            rows.existsById(1L)

        when:
            rows.insertReturning(new AssignedIdReturningEntity(2L, "Two"))
            rows.insertReturning(new AssignedIdReturningEntity(3L, "Three"))
            def updatedSet = mixed.updateReturning([new AssignedIdReturningEntity(1L, "One")]).toCompletableFuture().get()
            def updatedOne = mixed.updateReturning(new AssignedIdReturningEntity(1L, "One")).toCompletableFuture().get()
            def deletedSet = mixed.deleteReturning(new AssignedIdReturningEntity(1L, "One")).toCompletableFuture().get()
            def deletedFirst = mixed.deleteReturning([new AssignedIdReturningEntity(2L, "Two"), new AssignedIdReturningEntity(3L, "Three")]).toCompletableFuture().get()

        then:
            updatedSet instanceof Set
            updatedSet*.title == ["One"]
            updatedOne instanceof Set
            updatedOne*.title == ["One"]
            deletedSet instanceof Set
            deletedSet*.title == ["One"]
            deletedFirst.title == "Two"
            rows.count() == 0

        cleanup:
            rows.deleteAll()
    }

    void "test an asynchronous delete with a query of its own returns every row of an entity, and deletes each of several"() {
        given:
            def rows = context.getBean(PostgresAssignedIdReturningRepository)
            def repository = context.getBean(PostgresAsyncReturningRepository)
            rows.deleteAll()
            def entities = (1L..5L).collect { new AssignedIdReturningEntity(it, it < 3 ? "same" : "Entity " + it) }
            entities.each { rows.insertReturning(it) }

        when:
            def same = repository.removeReturning(entities[0]).toCompletableFuture().get(30, TimeUnit.SECONDS)
            def several = repository.removeReturning(entities[2..3]).toCompletableFuture().get(30, TimeUnit.SECONDS)

        then:
            same*.id as Set == [1L, 2L] as Set
            several*.id as Set == [3L, 4L] as Set
            rows.findAll()*.id == [5L]

        cleanup:
            rows.deleteAll()
    }

    void "test a reactive delete with several entities and a query of its own deletes each of them"() {
        given:
            def rows = context.getBean(PostgresAssignedIdReturningRepository)
            rows.deleteAll()
            def entities = (1L..3L).collect { new AssignedIdReturningEntity(it, "Entity " + it) }
            entities.each { rows.insertReturning(it) }

        when:
            def removed = context.getBean(PostgresReactiveReturningRepository).removeReturning(entities.take(2)).collectList().block()

        then:
            removed*.id as Set == [1L, 2L] as Set
            rows.findAll()*.id == [3L]

        cleanup:
            rows.deleteAll()
    }

    void "test a reactive delete with an entity and a query of its own returns every row"() {
        given:
            def rows = context.getBean(PostgresAssignedIdReturningRepository)
            rows.deleteAll()
            (1L..3L).each { rows.insertReturning(new AssignedIdReturningEntity(it, it < 3 ? "same" : "other")) }

        when:
            def removed = context.getBean(PostgresReactiveReturningRepository).removeReturning(new AssignedIdReturningEntity(1L, "same")).collectList().block()

        then:
            removed*.id as Set == [1L, 2L] as Set
            rows.count() == 1

        cleanup:
            rows.deleteAll()
    }

    void "test async methods with an entity and a query of their own return every row"() {
        given:
            def rows = context.getBean(PostgresAssignedIdReturningRepository)
            def mixed = context.getBean(PostgresAsyncMixedReturningRepository)
            rows.deleteAll()
            (1L..3L).each { rows.insertReturning(new AssignedIdReturningEntity(it, it < 3 ? "same" : "other")) }

        when:
            def renamed = mixed.renameReturning(new AssignedIdReturningEntity(1L, "same")).toCompletableFuture().get()
            def removed = mixed.removeReturning(new AssignedIdReturningEntity(1L, "renamed")).toCompletableFuture().get()

        then:
            renamed*.id as Set == [1L, 2L] as Set
            renamed*.title == ["renamed", "renamed"]
            removed*.id as Set == [1L, 2L] as Set
            rows.count() == 1

        cleanup:
            rows.deleteAll()
    }

    void "test async and reactive methods report a missing row as the synchronous method does"() {
        given:
            def rows = context.getBean(PostgresAssignedIdReturningRepository)
            rows.deleteAll()
            def missing = new AssignedIdReturningEntity(100L, "Missing")

        when:
            call(missing)

        then:
            def e = thrown(Exception)
            (e instanceof ExecutionException ? e.cause : e).message == "Returning clause produced no results"

        where:
            call << [
                { context.getBean(PostgresAssignedIdReturningRepository).updateReturning(it) },
                { context.getBean(PostgresAsyncReturningRepository).updateReturning(it).toCompletableFuture().get() },
                { context.getBean(PostgresAsyncReturningRepository).deleteReturning(it).toCompletableFuture().get() },
                { context.getBean(PostgresReactiveReturningRepository).updateReturning(it).block() },
                { context.getBean(PostgresReactiveReturningRepository).deleteReturning(it).block() }
            ]
    }

    void "test procedure"() {
        expect:
            bookRepository.add1(123) == 124
            bookRepository.add1Aliased(123) == 124
    }

    void "test escaped"() {
        when:
            def escaped = bookRepository.reproduceColonErrorEscaped()
        then:
            escaped == 'one:two:three'
    }

    void "test native query with nullable property"() {
        given:
            setupBooks()
        when:
            def books1 = bookRepository.listNativeBooksNullableSearch(null, null)
            def books1Sorted = bookRepository.listNativeBooksNullableSearch(null, Sort.of(Sort.Order.asc("title")))
        then:
            books1.size() == 8
            books1Sorted.size() == 8
            // verify native query with given sort returned sorted results as expected
            def book1Titles = books1.stream().map(b -> b.title).sorted().toList()
            book1Titles.size() == 8
            for (int i = 0; i < book1Titles.size(); i++) {
                def title = book1Titles[i]
                def book1Sorted = books1Sorted[i]
                title == book1Sorted.title
            }
        when:
            def books2 = bookRepository.listNativeBooksNullableSearch("The Stand", null)
        then:
            books2.size() == 1
        when:
            def books3 = bookRepository.listNativeBooksNullableSearch("Xyz", null)
        then:
            books3.size() == 0
        when:
            def books4 = bookRepository.listNativeBooksNullableListSearch(["The Stand", "FFF"])
        then:
            books4.size() == 1
        when:
            def books5 = bookRepository.listNativeBooksNullableListSearch(["Xyz", "FFF"])
        then:
            books5.size() == 0
        when:
            def books6 = bookRepository.listNativeBooksNullableListSearch([])
        then:
            books6.size() == 0
        when:
            def books7 = bookRepository.listNativeBooksNullableListSearch(null)
        then:
            books7.size() == 0
        when:
            def books8 = bookRepository.listNativeBooksNullableArraySearch(new String[]{"Xyz", "Ffff", "zzz"})
        then:
            books8.size() == 0
        when:
            def books9 = bookRepository.listNativeBooksNullableArraySearch(new String[]{})
        then:
            books9.size() == 0
        when:
            def books11 = bookRepository.listNativeBooksNullableArraySearch(null)
        then:
            books11.size() == 0
        then:
            def books12 = bookRepository.listNativeBooksNullableArraySearch(new String[]{"The Stand"})
        then:
            books12.size() == 1
    }

    void "test update returning book"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            book.title = "Xyz"
            Book newBook = bookRepository.updateReturning(book)
            book.title = "old"
        then:
            newBook.title == "Xyz"
            newBook.postLoad == 1
            newBook.postUpdate == 1
            book.postLoad == 1
            book.preUpdate == 1
    }

    void "test update returning books"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            def books = bookRepository.findByAuthorName(book.author.name)
            books.forEach {
                it.title += "UPDATED"
            }
            List<Book> newBooks = bookRepository.updateReturning(books)
            book.title = "old"
        then:
            newBooks.size() == 2
            newBooks.forEach {
                assert it.title.endsWith("UPDATED")
                assert it.postLoad == 1
                assert it.postUpdate == 1
            }
            books.forEach {
                assert it.postLoad == 1
                assert it.preUpdate == 1
            }
    }

    void "test insert returning book"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")
            def bookToCreate = new Book(title: "My book", totalPages: 123, author: book.author)
        when:
            def newBook = bookRepository.saveReturning(
                    bookToCreate
            )
        then:
            newBook.id
            !newBook.is(bookToCreate)
            bookToCreate.prePersist == 1
            newBook.postLoad == 1
            newBook.postPersist == 1
            bookRepository.findById(newBook.id).get().title == "My book"
            bookRepository.findByTitle("My book")
    }

    void "test returning insert update and delete with assigned id"() {
        given:
            def repository = context.getBean(PostgresAssignedIdReturningRepository)
            repository.deleteAll()
            def entity = new AssignedIdReturningEntity(1L, "Assigned Insert")

        when:
            def inserted = repository.insertReturning(entity)

        then:
            !inserted.is(entity)
            inserted.id == 1L
            inserted.title == "Assigned Insert"
            repository.findById(1L).get().title == "Assigned Insert"

        when:
            inserted.title = "Assigned Update"
            def updated = repository.updateReturning(inserted)

        then:
            !updated.is(inserted)
            updated.id == 1L
            updated.title == "Assigned Update"
            repository.findById(1L).get().title == "Assigned Update"

        when:
            def deleted = repository.deleteReturning(updated)

        then:
            deleted.id == 1L
            deleted.title == "Assigned Update"
            !repository.existsById(1L)

        when:
            def entities = [
                    new AssignedIdReturningEntity(2L, "Assigned Insert 2"),
                    new AssignedIdReturningEntity(3L, "Assigned Insert 3")
            ]
            def insertedEntities = repository.insertReturning(entities)

        then:
            insertedEntities*.id == [2L, 3L]
            insertedEntities*.title == ["Assigned Insert 2", "Assigned Insert 3"]
            repository.findById(2L).get().title == "Assigned Insert 2"
            repository.findById(3L).get().title == "Assigned Insert 3"

        when:
            insertedEntities[0].title = "Assigned Update 2"
            insertedEntities[1].title = "Assigned Update 3"
            def updatedEntities = repository.updateReturning(insertedEntities)

        then:
            updatedEntities*.id == [2L, 3L]
            updatedEntities*.title == ["Assigned Update 2", "Assigned Update 3"]
            repository.findById(2L).get().title == "Assigned Update 2"
            repository.findById(3L).get().title == "Assigned Update 3"

        when:
            def deletedEntities = repository.deleteReturning(updatedEntities)

        then:
            deletedEntities*.id == [2L, 3L]
            deletedEntities*.title == ["Assigned Update 2", "Assigned Update 3"]
            !repository.existsById(2L)
            !repository.existsById(3L)
    }

    void "test insert returning books"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")

            def booksToCreate = List.of(
                    new Book(title: "My book 1", totalPages: 123, author: book.author),
                    new Book(title: "My book 2", totalPages: 123, author: book.author),
                    new Book(title: "My book 3", totalPages: 123, author: book.author),
            )
        when:
            def newBooks = bookRepository.saveReturning(
                    booksToCreate
            )
        then:
            newBooks.size() == 3
            newBooks[0].id
            !newBooks[0].is(booksToCreate[0])
            newBooks[0].title == "My book 1"
            newBooks[1].title == "My book 2"
            newBooks[2].title == "My book 3"
            def newBook = newBooks[0]
            bookRepository.findById(newBook.id).get().title == "My book 1"
            bookRepository.findByTitle("My book 1")
            booksToCreate.forEach {
                assert it.prePersist == 1
            }
            newBooks.forEach {
                assert it.postLoad == 1
                assert it.postPersist == 1
            }
    }

    void "test custom insert returning book"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")
        when:
            def newBook = bookRepository.customInsertReturningBook(
                    book.getAuthor().getId(),
                    null,
                    "My book",
                    123,
                    null,
                    LocalDateTime.now()
            )
        then:
            bookRepository.findById(newBook.id).get().title == "My book"
            bookRepository.findByTitle("My book")
    }

    void "test custom insert returning books"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")
        when:
            def newBooks = bookRepository.customInsertReturningBooks(
                    book.getAuthor().getId(),
                    null,
                    "My book",
                    123,
                    null,
                    LocalDateTime.now()
            )
        then:
            newBooks.size() == 1
            def newBook = newBooks[0]
            bookRepository.findById(newBook.id).get().title == "My book"
            bookRepository.findByTitle("My book")
    }

    void "test custom insert returning optional id when no row produced"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")
        when:
            def firstInsert = bookRepository.customInsertReturningIdIfTitleNotExists(
                    book.getAuthor().getId(),
                    null,
                    "My unique book",
                    123,
                    null,
                    LocalDateTime.now()
            )
            def secondInsert = bookRepository.customInsertReturningIdIfTitleNotExists(
                    book.getAuthor().getId(),
                    null,
                    "My unique book",
                    123,
                    null,
                    LocalDateTime.now()
            )
        then:
            firstInsert.present
            secondInsert.empty
    }

    void "test custom update returning optional id when no row produced"() {
        given:
            setupBooks()
        when:
            def firstUpdate = bookRepository.customUpdateReturningIdIfTitleMatches("Pet Cemetery", "Pet Cemetery Updated")
            def secondUpdate = bookRepository.customUpdateReturningIdIfTitleMatches("Pet Cemetery", "Pet Cemetery Updated Again")
        then:
            firstUpdate.present
            secondUpdate.empty
            bookRepository.findByTitle("Pet Cemetery Updated")
    }

    void "test custom delete returning optional id when no row produced"() {
        given:
            setupBooks()
        when:
            def firstDelete = bookRepository.customDeleteReturningIdByTitle("Pet Cemetery")
            def secondDelete = bookRepository.customDeleteReturningIdByTitle("Pet Cemetery")
        then:
            firstDelete.present
            secondDelete.empty
    }

    void "test update returning book title"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            book.title = "Xyz"
            String newTitle = bookRepository.updateReturningTitle(book)
        then:
            newTitle == "Xyz"
            bookRepository.findById(book.id).get().title == "Xyz"
    }

    void "test update returning book title 2"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")
        when:
            String newTitle = bookRepository.updateReturningTitle(book.id, "Xyz")
        then:
            newTitle == "Xyz"
            bookRepository.findById(book.id).get().title == "Xyz"
    }

    void "test update returning book title 3"() {
        given:
            setupBooks()
            def book = bookRepository.findByTitle("Pet Cemetery")
        when:
            String newTitle = bookRepository.updateByIdReturningTitle(book.id, "Xyz")
        then:
            newTitle == "Xyz"
            bookRepository.findById(book.id).get().title == "Xyz"
    }

    void "test update all books with author and returning books"() {
        given:
            setupBooks()
            def books = bookRepository.findAll()
            def petCemetery = bookRepository.findByTitle("Pet Cemetery")
        when:
            def b = bookRepository.updateReturning(petCemetery.author.id)
        then:
            b.size() == books.size()
        when:
            def allBooks = bookRepository.findAll()
        then:
            allBooks.forEach {
                assert it.author.id == petCemetery.author.id
            }
            b.forEach {
                assert it.postLoad == 1
            }
    }

    void "test update all books with author and returning a book"() {
        given:
            setupBooks()
            def petCemetery = bookRepository.findByTitle("Pet Cemetery")
        when:
            def b = bookRepository.modifyReturning(petCemetery.author.id)
        then:
            b.author.id == petCemetery.author.id
        when:
            def allBooks = bookRepository.findAll()
        then:
            allBooks.forEach {
                assert it.author.id == petCemetery.author.id
            }
    }

    void "test custom update all books with author and returning books"() {
        given:
            setupBooks()
            def books = bookRepository.findAll()
            def petCemetery = bookRepository.findByTitle("Pet Cemetery")
        when:
            def b = bookRepository.customUpdateReturningBooks(petCemetery.author.id)
        then:
            b.size() == books.size()
        when:
            def allBooks = bookRepository.findAll()
        then:
            allBooks.forEach {
                assert it.author.id == petCemetery.author.id
            }
            b.forEach {
                assert it.postLoad == 1
            }
    }

    void "test custom update all books with author and returning a book"() {
        given:
            setupBooks()
            def petCemetery = bookRepository.findByTitle("Pet Cemetery")
        when:
            def b = bookRepository.customUpdateReturningBook(petCemetery.author.id)
        then:
            b.author.id == petCemetery.author.id
            b.postLoad == 1
        when:
            def allBooks = bookRepository.findAll()
        then:
            allBooks.forEach {
                assert it.author.id == petCemetery.author.id
            }
    }

    void "test delete returning book"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            Book deletedBook = bookRepository.deleteReturning(book)
        then:
            deletedBook.id == book.id
            deletedBook.title == book.title
            deletedBook.postLoad == 1
    }

    void "test delete returning book custom query"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            Book deletedBook = bookRepository.customDeleteOne(book.id)
        then:
            deletedBook.id == book.id
            deletedBook.title == book.title
            deletedBook.postLoad == 1
    }

    void "test delete returning title book"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            String deletedTitle = bookRepository.deleteReturningTitle(book)
        then:
            deletedTitle == book.title
            bookRepository.findById(book.id).isEmpty()
    }

    void "test delete returning last updated book"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            LocalDateTime lastUpdated = bookRepository.deleteReturningLastUpdated(book.id, book.title)
        then:
            lastUpdated == book.lastUpdated
            bookRepository.findById(book.id).isEmpty()
    }

    void "test delete returning last updated book 2"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            LocalDateTime lastUpdated = bookRepository.deleteByIdAndTitleReturningLastUpdated(book.id, book.title)
        then:
            lastUpdated == book.lastUpdated
            bookRepository.findById(book.id).isEmpty()
    }

    void "test delete returning books"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            def books = bookRepository.findByAuthorName(book.author.name)
            List<Book> deletedBooks = bookRepository.deleteReturning(books)
        then:
            deletedBooks.size() == books.size()
            deletedBooks[0].id == books[0].id
            deletedBooks[0].title == books[0].title
            bookRepository.findByAuthorName(book.author.name).isEmpty()
    }

    void "test delete returning author books"() {
        given:
            setupBooks()
        when:
            def book = bookRepository.findByTitle("Pet Cemetery")
            def books = bookRepository.findByAuthorName(book.author.name)
            List<Book> deletedBooks = bookRepository.deleteReturning(book.author.id)
        then:
            deletedBooks.size() == books.size()
            deletedBooks[0].id == books[0].id
            deletedBooks[0].title == books[0].title
            bookRepository.findByAuthorName(book.author.name).isEmpty()
    }

    void "test custom delete all"() {
        given:
            setupBooks()
        when:
            def allBooks = bookRepository.findAll().sort {it.id }
            def deletedBooks = bookRepository.customDeleteAll().sort {it.id }
        then:
            allBooks.size() == deletedBooks.size()
            allBooks.eachWithIndex { book, index ->
                def deletedBook = deletedBooks[index]
                assert book.id == deletedBook.id
                assert book.title == deletedBook.title
            }
    }

    void "test DTO with and without constructor"() {
        when:"Retrieve DTO using Jdbc Operations"
        def result0 = dtoTestService.getDto(0, PostgresDtoTestService.DtoWithoutConstructor.class)
        def result1 = dtoTestService.getDto(1, PostgresDtoTestService.DtoWithAllArgsConstructor.class)
        def result2 = dtoTestService.getDto(2, PostgresDtoTestService.DtoRecord.class)
        then:
        result0.id == 0
        result1.id == 1
        result2.id() == 2
        result0.tags == ["foo", "bar"]
        result1.tags == ["foo", "bar"]
        result2.tags() == ["foo", "bar"]
        when:"Retrieve DTO using repository"
        result0 = dtoTestService.getDtoUsingRepository(0, PostgresDtoTestService.DtoWithoutConstructor.class)
        result1 = dtoTestService.getDtoUsingRepository(1, PostgresDtoTestService.DtoWithAllArgsConstructor.class)
        result2 = dtoTestService.getDtoUsingRepository(2, PostgresDtoTestService.DtoRecord.class)
        then:
        result0.id == 0
        result1.id == 1
        result2.id() == 2
        result0.tags == ["foo", "bar"]
        result1.tags == ["foo", "bar"]
        result2.tags() == ["foo", "bar"]
    }

    private Owner createOwner(String name) {
        Owner owner = new Owner(name)
        return ownerRepository.save(owner)
    }

    void 'test uppercase column names'() {
        given:
        createOwner("George Franklin")
        createOwner("Betty Davis")
        createOwner("Eduardo Rodriquez")
        createOwner("Harold Davis")
        createOwner("Peter McTavish")
        createOwner("Jean Coleman")
        createOwner("Jeff Black")
        createOwner("Maria Escobito")
        when:
        def owners = ownerRepository.findByNameContainingIgnoreCase("davis", Sort.of(Sort.Order.asc("name")))
        then:
        owners.size() == 2
        when:
        owners = ownerRepository.findByNameNativeQuery("Eduardo Rodriquez")
        then:
        owners.size() == 1
        cleanup:
        ownerRepository.deleteAll()
    }
}
