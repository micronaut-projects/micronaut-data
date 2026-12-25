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
package io.micronaut.data.jdbc.postgres

import io.micronaut.context.ApplicationContext
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Student
import io.micronaut.transaction.SynchronousTransactionManager
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException

class PostgresReturningOptimisticLockSpec extends Specification implements PostgresTestPropertyProvider {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(getProperties())

    @Shared
    PostgresStudentReturningRepository students = context.getBean(PostgresStudentReturningRepository)

    void setup() {
        // other specs share the database
        students.deleteAll()
    }

    void cleanup() {
        students.deleteAll()
    }

    void "test #kind update returning the current version of #count"() {
        given:
        def saved = students.saveAll([new Student("One"), new Student("Two")]).toList()
        def versions = saved*.version
        saved.each { it.name += " updated" }

        when:
        def returned = several
            ? result(context.getBean(repository).updateReturning(saved))
            : saved.collect { result(context.getBean(repository).updateReturning(it)) }

        then:
        returned*.name as Set == ["One updated", "Two updated"] as Set
        returned*.version == versions.collect { it + 1 }
        students.findAll()*.name as Set == ["One updated", "Two updated"] as Set

        where:
        [repository, several] << [REPOSITORIES, [false, true]].combinations()
        kind = kind(repository)
        count = several ? "several entities" : "an entity"
    }

    void "test #kind delete returning the current version of #count"() {
        given:
        def saved = students.saveAll([new Student("One"), new Student("Two")]).toList()

        when:
        def returned = several
            ? result(context.getBean(repository).deleteReturning(saved))
            : saved.collect { result(context.getBean(repository).deleteReturning(it)) }

        then:
        returned*.id as Set == saved*.id as Set
        students.count() == 0

        where:
        [repository, several] << [REPOSITORIES, [false, true]].combinations()
        kind = kind(repository)
        count = several ? "several entities" : "an entity"
    }

    void "test #kind #operation returning a stale version of #count"() {
        given:
        def current = students.save(new Student("Current"))
        def changed = students.save(new Student("Before"))
        def stale = students.findById(changed.id).get()
        changed.name = "Changed"
        students.update(changed)
        stale.name = "Stale"

        when:
        result(context.getBean(repository)."${operation}Returning"(several ? [current, stale] : stale))

        then:
        thrown(OptimisticLockException)
        students.findById(changed.id).get().name == "Changed"

        where:
        [repository, operation, several] << [REPOSITORIES, ["update", "delete"], [false, true]].combinations()
        kind = kind(repository)
        count = several ? "several entities" : "an entity"
    }

    void "test #operation returning a stale version of several entities in a transaction changes none"() {
        given:
        def current = students.save(new Student("Current"))
        def changed = students.save(new Student("Before"))
        def stale = students.findById(changed.id).get()
        changed.name = "Changed"
        students.update(changed)
        current.name = "Rolled back"

        when:
        context.getBean(SynchronousTransactionManager).executeWrite { students."${operation}Returning"([current, stale]) }

        then:
        thrown(OptimisticLockException)
        students.findAll()*.name as Set == ["Current", "Changed"] as Set

        where:
        operation << ["update", "delete"]
    }

    void "test #kind #operation returning a missing entity without a version"() {
        when:
        result(context.getBean(repository)."${operation}Returning"(new AssignedIdReturningEntity(100L, "Missing")))

        then:
        def e = thrown(DataAccessException)
        !(e instanceof OptimisticLockException)
        e.message == "Returning clause produced no results"

        where:
        [repository, operation] << [[PostgresAssignedIdReturningRepository, PostgresAsyncReturningRepository], ["update", "delete"]].combinations()
        kind = kind(repository)
    }

    private static final List<Class<?>> REPOSITORIES = [PostgresStudentReturningRepository, PostgresAsyncStudentReturningRepository]

    private static String kind(Class<?> repository) {
        repository.simpleName.contains("Async") ? "async" : "sync"
    }

    private static Object result(Object returned) {
        if (returned instanceof CompletionStage) {
            try {
                return returned.toCompletableFuture().get()
            } catch (ExecutionException e) {
                throw e.cause
            }
        }
        return returned
    }
}
