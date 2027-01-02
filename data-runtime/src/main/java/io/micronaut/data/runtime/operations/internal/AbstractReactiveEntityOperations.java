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
package io.micronaut.data.runtime.operations.internal;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.event.EntityEventContext;
import io.micronaut.data.event.EntityEventListener;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.runtime.event.DefaultEntityEventContext;
import org.jspecify.annotations.Nullable;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Abstract reactive entity operations.
 *
 * @param <Ctx> The operation context
 * @param <T>   The entity type
 * @param <Exc> The exception
 * @author Denis Stepanov
 * @since 3.3
 */
@Internal
public abstract class AbstractReactiveEntityOperations<Ctx extends OperationContext, T, Exc extends Exception> extends ReactiveEntityOperations<T, Exc> {

    protected final Ctx ctx;
    protected final ReactiveCascadeOperations<Ctx> cascadeOperations;
    protected final boolean insert;
    protected final boolean hasGeneratedId;
    protected Mono<Data> data;

    /**
     * Default constructor.
     *
     * @param ctx                 The context
     * @param cascadeOperations   The cascade operations
     * @param conversionService   The conversion service
     * @param entityEventListener The entity event listener
     * @param persistentEntity    The persistent entity
     * @param entity              The entity
     * @param insert              The insert
     */
    protected AbstractReactiveEntityOperations(Ctx ctx,
                                               ReactiveCascadeOperations<Ctx> cascadeOperations,
                                               ConversionService conversionService,
                                               EntityEventListener<Object> entityEventListener,
                                               RuntimePersistentEntity<T> persistentEntity,
                                               T entity,
                                               boolean insert) {
        super(entityEventListener, persistentEntity, conversionService);
        this.cascadeOperations = cascadeOperations;
        this.ctx = ctx;
        this.insert = insert;
        this.hasGeneratedId = insert && persistentEntity.hasIdentity() && persistentEntity.getIdentity().isGenerated();
        this.data = Mono.just(new Data(entity));
    }

    @Override
    protected void cascadePre(Relation.Cascade cascadeType) {
        doCascade(false, cascadeType);
    }

    @Override
    protected void cascadePost(Relation.Cascade cascadeType) {
        doCascade(true, cascadeType);
    }

    private void doCascade(boolean isPost, Relation.Cascade cascadeType) {
        this.data = data.flatMap(d -> {
            if (d.vetoed) {
                return Mono.just(d);
            }
            Mono<T> entity = cascadeOperations.cascadeEntity(ctx, d.entity, persistentEntity, isPost, cascadeType);
            return entity.map(e -> {
                d.entity = e;
                return d;
            });
        });
    }

    @Override
    protected boolean triggerPre(Function<EntityEventContext<Object>, Boolean> fn) {
        data = data.<Data>handle((d, sink) -> {
            if (!d.vetoed) {
                PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(sink.contextView()).orElse(PropagatedContext.empty());
                if (isNothingToPropagate(propagatedContext)) {
                    doTriggerPre(fn, d);
                } else {
                    propagatedContext.propagate(() -> doTriggerPre(fn, d));
                }
            }
            sink.next(d);
            // A listener failure must stay terminal, even with a downstream onErrorContinue
        }).onErrorStop();
        return false;
    }

    private void doTriggerPre(Function<EntityEventContext<Object>, Boolean> fn, Data d) {
        final DefaultEntityEventContext<T> event = new DefaultEntityEventContext<>(persistentEntity, d.entity);
        d.vetoed = !fn.apply((EntityEventContext<Object>) event);
        d.entity = event.getEntity();
    }

    @Override
    protected void triggerPost(Consumer<EntityEventContext<Object>> fn) {
        data = data.<Data>handle((d, sink) -> {
            if (!d.vetoed) {
                PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(sink.contextView()).orElse(PropagatedContext.empty());
                if (isNothingToPropagate(propagatedContext)) {
                    doTriggerPost(fn, d);
                } else {
                    propagatedContext.propagate(() -> doTriggerPost(fn, d));
                }
            }
            sink.next(d);
            // A listener failure must stay terminal, even with a downstream onErrorContinue
        }).onErrorStop();
    }

    private void doTriggerPost(Consumer<EntityEventContext<Object>> fn, Data d) {
        final DefaultEntityEventContext<T> event = new DefaultEntityEventContext<>(persistentEntity, d.entity);
        fn.accept((EntityEventContext<Object>) event);
        d.entity = event.getEntity();
    }

    /**
     * The listener can run without a propagation scope only when there is nothing to propagate or hide: no context in
     * the subscriber or on the calling thread. That holds only for the thread-local propagation, where an empty context
     * isn't bound. A scoped value binds even an empty context, which lets the listener call {@link PropagatedContext#get()}.
     *
     * @param propagatedContext The subscriber's context
     * @return true if the listener can run without a propagation scope
     */
    private static boolean isNothingToPropagate(PropagatedContext propagatedContext) {
        return propagatedContext.isEmpty() && PropagatedContext.supportsScopes() && !PropagatedContext.exists();
    }

    @Override
    public void veto(Predicate<T> predicate) {
        data = data.map(d -> {
            if (d.vetoed) {
                return d;
            }
            d.vetoed = predicate.test(d.entity);
            return d;
        });
    }

    private boolean notVetoed(Data data) {
        return !data.vetoed;
    }

    /**
     * @return The entity
     */
    @Override
    public Mono<T> getEntity() {
        return data.filter(this::notVetoed).map(d -> d.entity);
    }

    /**
     * @return The rows updated
     */
    public Mono<Number> getRowsUpdated() {
        return data.filter(this::notVetoed).<Number>map(d -> d.rowsUpdated).switchIfEmpty(Mono.just(0L));
    }

    /**
     * Internal entity data holder.
     */
    @SuppressWarnings("VisibilityModifier")
    protected final class Data {
        public T entity;
        @Nullable
        public Object filter;
        @Nullable
        public Map<QueryParameterBinding, Object> previousValues;
        public long rowsUpdated;
        public boolean vetoed = false;

        Data(T entity) {
            this.entity = entity;
        }

        /**
         * Get filter or the default value.
         * @param defaultFilter The default value
         * @param <B> The filter type
         * @return The value
         */
        public <B> B getFilterOrDefault(B defaultFilter) {
            return filter == null ? defaultFilter : (B) filter;
        }
    }
}
