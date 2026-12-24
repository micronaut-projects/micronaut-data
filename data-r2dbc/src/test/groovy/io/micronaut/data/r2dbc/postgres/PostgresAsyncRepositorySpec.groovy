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
package io.micronaut.data.r2dbc.postgres

import groovy.transform.Memoized
import io.micronaut.data.r2dbc.oraclexe.OracleBookAsyncRepository
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Student
import io.micronaut.data.tck.repositories.BookAsyncRepository
import io.micronaut.data.tck.repositories.PersonAsyncRepository
import io.micronaut.data.tck.tests.AbstractAsyncRepositorySpec

import java.util.concurrent.ExecutionException

class PostgresAsyncRepositorySpec extends AbstractAsyncRepositorySpec implements PostgresTestPropertyProvider {

    @Memoized
    @Override
    PersonAsyncRepository getPersonRepository() {
        return context.getBean(PostgresPersonAsyncRepository)
    }

    @Memoized
    @Override
    BookAsyncRepository getBookRepository() {
        return context.getBean(PostgresBookAsyncRepository)
    }

    void "test delete returning entities"() {
        given:
        def repository = context.getBean(PostgresAsyncAssignedIdReturningRepository)
        def entities = [1L, 2L, 3L].collect { new AssignedIdReturningEntity(it, "Entity " + it) }

        when:
        def inserted = repository.insertReturning(entities).toCompletableFuture().get()

        then:
        inserted*.title == ["Entity 1", "Entity 2", "Entity 3"]

        when:
        def deleted = repository.deleteReturning(inserted[0]).toCompletableFuture().get()
        def deletedAll = repository.deleteReturning(inserted[1..2]).toCompletableFuture().get()

        then:
        deleted.id == 1L
        deletedAll*.id as Set == [2L, 3L] as Set
        context.getBean(PostgresReactiveAssignedIdReturningRepository).count().block() == 0
    }

    void "test update returning an entity calls its listeners"() {
        given:
        def async = context.getBean(PostgresAsyncAssignedIdReturningRepository)
        def reactive = context.getBean(PostgresReactiveAssignedIdReturningRepository)
        reactive.insertReturning(new AssignedIdReturningEntity(10L, "Ten")).block()

        expect:
        async.updateReturning(new AssignedIdReturningEntity(10L, "Dix")).toCompletableFuture().get().title == "Dix"
        async.updateReturning(new AssignedIdReturningEntity(11L, "Missing")).toCompletableFuture().get() == null

        when: "the listener vetoes the update"
        def vetoed = new AssignedIdReturningEntity(10L, VetoingReturningEntityListener.VETOED)
        async.updateReturning(vetoed).toCompletableFuture().get()
        reactive.updateReturning(vetoed).block()

        then:
        reactive.findById(10L).block().title == "Dix"

        cleanup:
        reactive.deleteAll().block()
    }

    void "test methods with an entity and a query of their own return every row"() {
        given:
        def async = context.getBean(PostgresAsyncAssignedIdReturningRepository)
        def reactive = context.getBean(PostgresReactiveAssignedIdReturningRepository)
        (1L..3L).each { reactive.insertReturning(new AssignedIdReturningEntity(it, it < 3 ? "same" : "other")).block() }

        when:
        def renamed = async.renameReturning(new AssignedIdReturningEntity(1L, "same")).toCompletableFuture().get()
        def again = async.renameReactive(new AssignedIdReturningEntity(1L, "renamed")).collectList().block()
        def removed = async.removeReturning(new AssignedIdReturningEntity(1L, "reactive")).toCompletableFuture().get()

        then:
        renamed*.id as Set == [1L, 2L] as Set
        again*.title == ["reactive", "reactive"]
        removed*.id as Set == [1L, 2L] as Set
        reactive.findById(3L).block().title == "other"

        cleanup:
        reactive.deleteAll().block()
    }

    void "test update returning a versioned entity from a method that returns several"() {
        given:
        def repository = context.getBean(PostgresVersionedReturningRepository)
        def many = context.getBean(PostgresVersionedManyReturningRepository)
        def student = repository.save(new Student("Denis")).block()
        def stale = repository.findById(student.id).block()

        when:
        student.name = "Reactive"
        student = many.updateReturning(student).collectList().block().first()

        then:
        student.name == "Reactive"
        student.version == stale.version + 1

        when:
        student.name = "Async"
        student = many.modifyReturning(student).toCompletableFuture().get().first()

        then:
        student.name == "Async"
        student.version == stale.version + 2

        when: "a listener vetoes the update"
        def vetoed = repository.findById(student.id).block()
        vetoed.name = VetoingReturningEntityListener.VETOED
        many.updateReturning(vetoed).collectList().block()
        many.modifyReturning(vetoed).toCompletableFuture().get()

        then:
        repository.findById(student.id).block().name == "Async"

        when:
        many.updateReturning(stale).collectList().block()

        then:
        thrown(OptimisticLockException)

        when:
        many.modifyReturning(stale).toCompletableFuture().get()

        then:
        def e = thrown(ExecutionException)
        e.cause instanceof OptimisticLockException

        cleanup:
        repository.deleteAll().block()
    }

    void "test update returning a versioned entity"() {
        given:
        def repository = context.getBean(PostgresVersionedReturningRepository)
        def student = repository.save(new Student("Denis")).block()
        def stale = repository.findById(student.id).block()

        when:
        student.name = "Reactive"
        student = repository.updateReturning(student).block()

        then:
        student.name == "Reactive"
        student.version == stale.version + 1

        when:
        student.name = "Async"
        student = repository.modifyReturning(student).toCompletableFuture().get()

        then:
        student.name == "Async"
        student.version == stale.version + 2

        when: "a listener vetoes the update"
        def vetoed = repository.findById(student.id).block()
        vetoed.name = VetoingReturningEntityListener.VETOED
        repository.updateReturning(vetoed).block()
        repository.modifyReturning(vetoed).toCompletableFuture().get()

        then:
        repository.findById(student.id).block().name == "Async"

        when:
        repository.updateReturning(stale).block()

        then:
        thrown(OptimisticLockException)

        when:
        repository.modifyReturning(stale).toCompletableFuture().get()

        then:
        def e = thrown(ExecutionException)
        e.cause instanceof OptimisticLockException

        cleanup:
        repository.deleteAll().block()
    }
}
