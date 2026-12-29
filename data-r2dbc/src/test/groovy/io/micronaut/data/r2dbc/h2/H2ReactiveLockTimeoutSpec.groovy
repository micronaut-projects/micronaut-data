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
package io.micronaut.data.r2dbc.h2

import io.micronaut.data.r2dbc.transaction.R2dbcReactorTransactionOperations
import io.micronaut.data.tck.entities.Person
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.TransactionDefinition.Propagation
import io.r2dbc.spi.R2dbcException
import jakarta.inject.Inject
import reactor.core.publisher.Mono
import spock.lang.Issue
import spock.lang.Specification

import java.time.Duration
import java.util.function.Function

/**
 * While a transaction holds the lock of a row, a second transaction skips the row or fails at once on it.
 */
@MicronautTest(transactional = false)
class H2ReactiveLockTimeoutSpec extends Specification implements H2TestPropertyProvider {

    @Inject H2ReactivePersonRepository personRepository
    @Inject R2dbcReactorTransactionOperations transactionOperations

    @Override
    Map<String, String> getProperties() {
        // Longer than the 5 s the second transaction is given, as in the JDBC H2 tests: with H2's default of 2 s, a query
        // waiting for the lock would fail like NOWAIT does
        return H2TestPropertyProvider.super.getProperties() + ['r2dbc.datasources.default.url': 'r2dbc:h2:mem:///default;DB_CLOSE_DELAY=10;LOCK_TIMEOUT=10000']
    }

    def setup() {
        personRepository.deleteAll().block()
    }

    def cleanup() {
        personRepository.deleteAll().block()
    }

    @Issue("https://github.com/micronaut-projects/micronaut-data/issues/2942")
    void "test find for update skip locked"() {
        given:
            def people = personRepository.saveAll([new Person(name: "first"), new Person(name: "second"), new Person(name: "third")]).collectList().block()

        when: "another transaction reads the people while the first one is locked"
            def unlockedPeople = whileLocked(people[0].id) { personRepository.findAllOrderByIdForUpdate().collectList() }

        then: "the locked person is skipped"
            unlockedPeople*.name == ["second", "third"]
    }

    @Issue("https://github.com/micronaut-projects/micronaut-data/issues/2942")
    void "test find for update no wait"() {
        given:
            def person = personRepository.save(new Person(name: "first")).block()

        expect: "the person is found while it is not locked"
            inNewTransaction { personRepository.getByIdForUpdate(person.id) }.block().name == "first"

        when: "another transaction reads the person while it is locked"
            whileLocked(person.id) { personRepository.getByIdForUpdate(person.id) }

        then: "it fails instead of waiting for the lock"
            thrown(R2dbcException)
    }

    private <T> T whileLocked(Long id, Closure<Mono<T>> query) {
        return transactionOperations.withTransactionMono(TransactionDefinition.DEFAULT, { status ->
            personRepository.findByIdForUpdate(id).then(inNewTransaction(query))
        } as Function).block()
    }

    private <T> Mono<T> inNewTransaction(Closure<Mono<T>> query) {
        // Fails a query that waits for the lock instead of blocking the test
        return transactionOperations.withTransactionMono(TransactionDefinition.of(Propagation.REQUIRES_NEW), { status -> query() } as Function)
                .timeout(Duration.ofSeconds(5))
    }
}
