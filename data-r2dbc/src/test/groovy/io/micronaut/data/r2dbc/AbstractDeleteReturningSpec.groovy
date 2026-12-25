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
package io.micronaut.data.r2dbc

import io.micronaut.context.ApplicationContext
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.r2dbc.postgres.VetoingReturningEntityListener
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Student
import io.micronaut.test.support.TestPropertyProvider
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException

abstract class AbstractDeleteReturningSpec extends Specification implements TestPropertyProvider {

    static final String VETOED = VetoingReturningEntityListener.VETOED

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(getProperties())

    abstract DeleteReturningRepository<AssignedIdReturningEntity> getRepository()

    abstract DeleteReturningRepository<Student> getVersionedRepository()

    List<String> getRemovals() {
        return context.getBean(VetoingReturningEntityListener).removals
    }

    void setup() {
        repository.deleteAll().block()
        versionedRepository.deleteAll().block()
        removals.clear()
    }

    void "test #style delete returning one entity calls the removal listeners"() {
        given:
        repository.save(new AssignedIdReturningEntity(1L, "One")).block()

        when: "the entity differs from the row"
        def deleted = call(repository, new AssignedIdReturningEntity(1L, "Given"))

        then: "the listener gets the entity before and the deleted row after the removal"
        deleted.title == "One"
        removals == ["pre Given", "post One"]
        !repository.existsById(1L).block()

        where:
        style      | call
        "reactive" | { repo, entity -> repo.deleteReturning(entity).block() }
        "async"    | { repo, entity -> get(repo.removeReturning(entity)) }
    }

    void "test #style delete returning several entities calls the removal listeners"() {
        given:
        def entities = (1L..3L).collect { new AssignedIdReturningEntity(it, "Entity " + it) }
        repository.saveAll(entities).collectList().block()

        when:
        def deleted = call(repository, entities)

        then:
        deleted*.title == ["Entity 1", "Entity 2", "Entity 3"]
        removals == ["pre Entity 1", "post Entity 1", "pre Entity 2", "post Entity 2", "pre Entity 3", "post Entity 3"]
        repository.count().block() == 0

        where:
        style         | call
        "reactive"    | { repo, all -> repo.deleteReturning(all).collectList().block() }
        "async"       | { repo, all -> get(repo.removeReturning(all)) }
        "synchronous" | { repo, all -> repo.eraseReturning(all) }
    }

    void "test a listener vetoes a #style delete returning one entity"() {
        given:
        repository.save(new AssignedIdReturningEntity(1L, "One")).block()

        expect:
        call(repository, new AssignedIdReturningEntity(1L, VETOED)) == null
        removals == ["pre " + VETOED]
        repository.existsById(1L).block()

        where:
        style      | call
        "reactive" | { repo, entity -> repo.deleteReturning(entity).block() }
        "async"    | { repo, entity -> get(repo.removeReturning(entity)) }
    }

    void "test a listener vetoes one of the entities of a #style delete returning several"() {
        given:
        def entities = [new AssignedIdReturningEntity(1L, "One"), new AssignedIdReturningEntity(2L, VETOED), new AssignedIdReturningEntity(3L, "Three")]
        repository.saveAll(entities).collectList().block()

        when:
        def deleted = call(repository, entities)

        then: "only the deleted entities are returned"
        deleted*.id == [1L, 3L]
        removals == ["pre One", "post One", "pre " + VETOED, "pre Three", "post Three"]
        repository.findAll().collectList().block()*.id == [2L]

        when: "all are vetoed"
        deleted = call(repository, [entities[1]])

        then:
        deleted.isEmpty()
        repository.existsById(2L).block()

        where:
        style         | call
        "reactive"    | { repo, all -> repo.deleteReturning(all).collectList().block() }
        "async"       | { repo, all -> get(repo.removeReturning(all)) }
        "synchronous" | { repo, all -> repo.eraseReturning(all) }
    }

    void "test delete returning a missing entity"() {
        given:
        def missing = new AssignedIdReturningEntity(100L, "Missing")

        expect:
        repository.deleteReturning(missing).block() == null
        get(repository.removeReturning(missing)) == null
        repository.deleteReturning([missing]).collectList().block().isEmpty()
        get(repository.removeReturning([missing])).isEmpty()
        removals.every { it == "pre Missing" }
    }

    void "test delete returning a versioned entity"() {
        given:
        def students = ["One", "Two", "Three", VETOED].collect { versionedRepository.save(new Student(it)).block() }

        when: "the versions match"
        def deleted = [versionedRepository.deleteReturning(students[0]).block(),
                       versionedRepository.deleteReturning([students[1], students[3]]).collectList().block(),
                       get(versionedRepository.removeReturning(students[2])),
                       get(versionedRepository.removeReturning(students[3]))]

        then: "a vetoed removal is left out of the version check"
        deleted[0].name == "One"
        deleted[1]*.name == ["Two"]
        deleted[2].name == "Three"
        deleted[3] == null
        versionedRepository.findAll().collectList().block()*.name == [VETOED]
    }

    void "test delete returning a stale version with #method"() {
        given:
        def student = versionedRepository.save(new Student("Current")).block()
        def stale = versionedRepository.findById(student.id).block()
        versionedRepository.update(student).block()
        removals.clear()

        when:
        call(versionedRepository, stale)

        then:
        def e = thrown(Exception)
        (e instanceof ExecutionException ? e.cause : e) instanceof OptimisticLockException
        removals == ["pre Current"]
        versionedRepository.existsById(student.id).block()

        where:
        method                                | call
        "a reactive method for one entity"    | { repo, entity -> repo.deleteReturning(entity).block() }
        "a reactive method for several"       | { repo, entity -> repo.deleteReturning([entity]).collectList().block() }
        "an async method for one entity"      | { repo, entity -> get(repo.removeReturning(entity)) }
        "an async method for several"         | { repo, entity -> get(repo.removeReturning([entity])) }
    }

    void "test #style delete returning several fails if one of them is stale"() {
        given:
        def current = versionedRepository.save(new Student("Current")).block()
        def student = versionedRepository.save(new Student("Before")).block()
        def stale = versionedRepository.findById(student.id).block()
        versionedRepository.update(student).block()

        when:
        call(versionedRepository, [current, stale])

        then: "the entity with the current version is not returned on its own"
        def e = thrown(Exception)
        (e instanceof ExecutionException ? e.cause : e) instanceof OptimisticLockException
        versionedRepository.existsById(student.id).block()

        where:
        style         | call
        "reactive"    | { repo, all -> repo.deleteReturning(all).collectList().block() }
        "async"       | { repo, all -> get(repo.removeReturning(all)) }
        "synchronous" | { repo, all -> repo.eraseReturning(all) }
    }

    protected static <T> T get(CompletionStage<T> stage) {
        return stage.toCompletableFuture().get()
    }
}
