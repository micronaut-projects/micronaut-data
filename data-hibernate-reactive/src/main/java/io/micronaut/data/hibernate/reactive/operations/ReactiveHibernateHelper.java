/*
 * Copyright 2017-2022 original authors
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
package io.micronaut.data.hibernate.reactive.operations;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import org.jspecify.annotations.Nullable;
import org.hibernate.reactive.common.spi.Implementor;
import org.hibernate.reactive.stage.Stage;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Helper to convert Hibernate Reactive's {@link CompletionStage} API to Reactor.
 *
 * @author Denis Stepanov
 * @since 3.5.0
 */
@Internal
final class ReactiveHibernateHelper {

    private final Stage.SessionFactory sessionFactory;
    private final Scheduler contextScheduler;

    ReactiveHibernateHelper(Stage.SessionFactory sessionFactory) {
        this.sessionFactory = sessionFactory;
        contextScheduler = Schedulers.fromExecutor(((Implementor) sessionFactory).getContext());
    }

    <T> Mono<T> find(Stage.Session session, Class<T> entityClass, Object id) {
        return monoFromCompletionStage(() -> session.find(entityClass, id));
    }

    <T> Flux<T> list(Stage.SelectionQuery<T> query) {
        return monoFromCompletionStage(query::getResultList).flatMapMany(Flux::fromIterable);
    }

    <T> Mono<T> persist(Stage.Session session, T entity) {
        return monoFromCompletionStage(() -> session.persist(entity)).thenReturn(entity);
    }

    <T> Mono<T> merge(Stage.Session session, T entity) {
        return monoFromCompletionStage(() -> session.merge(entity));
    }

    <T> Mono<Void> remove(Stage.Session session, T entity) {
        return monoFromCompletionStage(() -> session.remove(entity));
    }

    <T> Flux<T> mergeAll(Stage.Session session, Iterable<T> entities) {
        List<T> list = CollectionUtils.iterableToList(entities);
        return monoFromCompletionStage(() -> session.merge(list.toArray()))
            .thenReturn(list)
            .flatMapMany(Flux::fromIterable);
    }

    <T> Flux<T> persistAll(Stage.Session session, Iterable<T> entities) {
        List<T> list = CollectionUtils.iterableToList(entities);
        return monoFromCompletionStage(() -> session.persist(list.toArray()))
            .thenReturn(list)
            .flatMapMany(Flux::fromIterable);
    }

    <T> Mono<Number> removeAll(Stage.Session session, Iterable<T> entities) {
        List<T> list = CollectionUtils.iterableToList(entities);
        return monoFromCompletionStage(() -> session.remove(list.toArray()))
            .thenReturn(list.size());
    }

    Mono<Void> flush(Stage.Session session) {
        return monoFromCompletionStage(session::flush);
    }

    <T> Mono<T> singleResult(Stage.SelectionQuery<T> query) {
        return monoFromCompletionStage(query::getSingleResult);
    }

    Mono<Integer> executeUpdate(Stage.MutationQuery query) {
        return monoFromCompletionStage(query::executeUpdate);
    }

    Mono<Stage.Session> openSession() {
        return monoFromCompletionStage(sessionFactory::openSession).subscribeOn(contextScheduler);
    }

    Mono<Void> closeSession(Stage.Session session) {
        return monoFromCompletionStage(session::close);
    }

    /**
     * Run the work in a transaction. The transaction begins and ends on the session's thread: the work can complete
     * on another thread, for example when it waits for a future completed elsewhere.
     *
     * @param session         The session
     * @param sessionScheduler The scheduler of the session's thread, if known
     * @param work            The work
     * @param onTerminate     Invoked once the transaction has completed, before any result is emitted
     * @param <T>             The result type
     * @return The result
     */
    <T> Flux<T> withTransactionFlux(Stage.Session session, @Nullable Scheduler sessionScheduler, Function<Stage.Transaction, Flux<T>> work, Runnable onTerminate) {
        Scheduler scheduler = sessionScheduler == null ? contextScheduler : sessionScheduler;
        return Flux.deferContextual(contextView -> monoFromCompletionStage(() -> session.withTransaction(tx -> work.apply(tx).collectList().contextWrite(contextView).publishOn(scheduler).toFuture()))
            .doOnTerminate(onTerminate)
            .flatMapIterable(it -> it))
            .subscribeOn(scheduler, false);
    }

    /**
     * Run the work in a transaction. The transaction begins and ends on the session's thread: the work can complete
     * on another thread, for example when it waits for a future completed elsewhere.
     *
     * @param session         The session
     * @param sessionScheduler The scheduler of the session's thread, if known
     * @param work            The work
     * @param onTerminate     Invoked once the transaction has completed, before the result is emitted
     * @param <T>             The result type
     * @return The result
     */
    <T> Mono<T> withTransactionMono(Stage.Session session, @Nullable Scheduler sessionScheduler, Function<Stage.Transaction, Mono<T>> work, Runnable onTerminate) {
        Scheduler scheduler = sessionScheduler == null ? contextScheduler : sessionScheduler;
        return Mono.deferContextual(contextView -> monoFromCompletionStage(() -> session.withTransaction(tx -> work.apply(tx).contextWrite(contextView).publishOn(scheduler).toFuture()))
                .doOnTerminate(onTerminate))
            .subscribeOn(scheduler);
    }

    <T> Mono<T> monoFromCompletionStage(Supplier<CompletionStage<T>> supplier) {
        return Mono.fromCompletionStage(supplier);
    }

}
