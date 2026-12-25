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

abstract class AbstractUpdateReturningSpec extends Specification implements TestPropertyProvider {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(getProperties())

    abstract UpdateReturningRepository<AssignedIdReturningEntity> getRepository()

    abstract UpdateReturningRepository<Student> getVersionedRepository()

    List<String> getLoads() {
        return context.getBean(VetoingReturningEntityListener).loads
    }

    void setup() {
        repository.deleteAll().block()
        versionedRepository.deleteAll().block()
        loads.clear()
    }

    void "test update returning a missing entity gives an empty result"() {
        given:
        repository.save(new AssignedIdReturningEntity(1L, "One")).block()
        def missing = new AssignedIdReturningEntity(100L, "Missing")

        expect:
        repository.updateReturning(missing).block() == null
        get(repository.modifyReturning(missing)) == null
        repository.updateReturning([missing]).collectList().block().isEmpty()
        get(repository.modifyReturning([missing])).isEmpty()

        and: "only the updated entities are returned"
        repository.updateReturning([missing, new AssignedIdReturningEntity(1L, "Uno")]).collectList().block()*.title == ["Uno"]
        loads == ["Uno"]
    }

    void "test update returning a versioned entity with #method"() {
        given:
        def student = versionedRepository.save(new Student("Before")).block()
        def version = student.version
        student.name = "After"
        loads.clear()

        when:
        def updated = call(versionedRepository, student)

        then:
        updated.name == "After"
        updated.version == version + 1
        loads == ["After"]

        where:
        method << METHODS.keySet()
        call = METHODS[method]
    }

    void "test update returning a stale version with #method"() {
        given:
        def student = versionedRepository.save(new Student("Before")).block()
        def stale = versionedRepository.findById(student.id).block()
        student.name = "Current"
        versionedRepository.update(student).block()
        stale.name = "Stale"
        loads.clear()

        when:
        call(versionedRepository, stale)

        then:
        def e = thrown(Exception)
        (e instanceof ExecutionException ? e.cause : e) instanceof OptimisticLockException
        loads.isEmpty()
        versionedRepository.findById(student.id).block().name == "Current"

        where:
        method << METHODS.keySet()
        call = METHODS[method]
    }

    private static final Map<String, Closure<Student>> METHODS = [
        "a reactive method for one entity": { repo, entity -> repo.updateReturning(entity).block() },
        "a reactive method for several"   : { repo, entity -> repo.updateReturning([entity]).collectList().block()[0] },
        "an async method for one entity"  : { repo, entity -> get(repo.modifyReturning(entity)) },
        "an async method for several"     : { repo, entity -> get(repo.modifyReturning([entity]))[0] }
    ]

    protected static <T> T get(CompletionStage<T> stage) {
        return stage.toCompletableFuture().get()
    }
}
