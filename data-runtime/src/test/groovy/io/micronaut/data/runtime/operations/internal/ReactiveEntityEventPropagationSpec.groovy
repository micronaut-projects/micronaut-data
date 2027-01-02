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
package io.micronaut.data.runtime.operations.internal

import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.core.async.propagation.ReactorPropagation
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextConfiguration
import io.micronaut.core.propagation.PropagatedContextElement
import io.micronaut.data.annotation.Relation
import io.micronaut.data.event.EntityEventContext
import io.micronaut.data.event.EntityEventListener
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.runtime.config.DevSchemaAuthor
import reactor.core.publisher.Flux
import reactor.util.context.Context
import spock.lang.Specification
import spock.lang.Unroll

import java.util.function.Supplier

class ReactiveEntityEventPropagationSpec extends Specification {

    static final RuntimePersistentEntity<DevSchemaAuthor> ENTITY = new RuntimePersistentEntity<>(DevSchemaAuthor)

    @Unroll
    void "#description: the listener of a single entity sees #expected"() {
        given:
            def listener = new RecordingListener()
            def op = new TestEntityOperations(listener, new DevSchemaAuthor())

        when:
            op.triggerPre({ ctx -> listener.prePersist(ctx) } as java.util.function.Function<EntityEventContext<Object>, Boolean>)
            op.triggerPost({ ctx -> listener.postPersist(ctx) } as java.util.function.Consumer<EntityEventContext<Object>>)
            subscribe(op.getEntity(), subscriberContext, threadContext)

        then:
            listener.pre == [expected]
            listener.post == [expected]

        where:
            description                       | subscriberContext | threadContext || expected
            "no context anywhere"             | null              | null          || "none"
            "subscriber context"              | "subscriber"      | null          || "subscriber"
            "subscriber and thread context"   | "subscriber"      | "thread"      || "subscriber"
            "thread context only"             | null              | "thread"      || "none"
            "empty subscriber, thread context"| "empty"           | "thread"      || "none"
    }

    @Unroll
    void "#description: the listener of a batch sees #expected"() {
        given:
            def listener = new RecordingListener()
            def op = new TestEntitiesOperations(listener, [new DevSchemaAuthor(), new DevSchemaAuthor()])

        when:
            op.triggerPre({ ctx -> listener.prePersist(ctx) } as java.util.function.Function<EntityEventContext<Object>, Boolean>)
            op.triggerPost({ ctx -> listener.postPersist(ctx) } as java.util.function.Consumer<EntityEventContext<Object>>)
            subscribe(op.getEntities(), subscriberContext, threadContext)

        then:
            listener.pre == [expected, expected]
            listener.post == [expected, expected]

        where:
            description                       | subscriberContext | threadContext || expected
            "no context anywhere"             | null              | null          || "none"
            "subscriber context"              | "subscriber"      | null          || "subscriber"
            "subscriber and thread context"   | "subscriber"      | "thread"      || "subscriber"
            "thread context only"             | null              | "thread"      || "none"
            "empty subscriber, thread context"| "empty"           | "thread"      || "none"
    }

    void "with scoped values, the listener without any context still sees a bound empty context"() {
        given:
            PropagatedContextConfiguration.set(PropagatedContextConfiguration.Mode.SCOPED_VALUE)
            def listener = new RecordingListener()
            def single = new TestEntityOperations(listener, new DevSchemaAuthor())
            def batch = new TestEntitiesOperations(listener, [new DevSchemaAuthor(), new DevSchemaAuthor()])

        when:
            [single, batch].each { op ->
                op.triggerPre({ ctx -> listener.prePersist(ctx) } as java.util.function.Function<EntityEventContext<Object>, Boolean>)
                op.triggerPost({ ctx -> listener.postPersist(ctx) } as java.util.function.Consumer<EntityEventContext<Object>>)
            }
            subscribe(single.getEntity(), null, null)
            subscribe(batch.getEntities(), null, null)

        then: "PropagatedContext.get() doesn't throw in the listener"
            listener.preBound == [true, true, true]
            listener.postBound == [true, true, true]

        cleanup:
            PropagatedContextConfiguration.reset()
    }

    @Unroll
    void "a failing #phase listener stays a terminal error with a downstream onErrorContinue, for #kind"() {
        given:
            def failure = new IllegalStateException("listener failed")
            def single = new TestEntityOperations(new RecordingListener(), new DevSchemaAuthor())
            def batch = new TestEntitiesOperations(new RecordingListener(), [new DevSchemaAuthor(), new DevSchemaAuthor()])
            def op = kind == "single" ? single : batch
            if (phase == "pre") {
                op.triggerPre({ ctx -> throw failure } as java.util.function.Function<EntityEventContext<Object>, Boolean>)
            } else {
                op.triggerPost({ ctx -> throw failure } as java.util.function.Consumer<EntityEventContext<Object>>)
            }
            def publisher = kind == "single" ? Flux.from(single.getEntity()) : Flux.from(batch.getEntities())

        when:
            publisher.onErrorContinue((e, o) -> { }).collectList().block()

        then:
            def e = thrown(IllegalStateException)
            e.is(failure)

        where:
            [phase, kind] << [["pre", "post"], ["single", "batch"]].combinations()
    }

    private static void subscribe(org.reactivestreams.Publisher<?> publisher, String subscriberContext, String threadContext) {
        def flux = Flux.from(publisher)
        if (subscriberContext == "empty") {
            flux = flux.contextWrite(ReactorPropagation.addPropagatedContext(Context.empty(), PropagatedContext.empty()))
        } else if (subscriberContext != null) {
            flux = flux.contextWrite(ReactorPropagation.addPropagatedContext(Context.empty(), PropagatedContext.empty().plus(new Marker(subscriberContext))))
        }
        def finalFlux = flux
        Supplier<List<Object>> block = { -> finalFlux.collectList().block() } as Supplier<List<Object>>
        if (threadContext == null) {
            block.get()
        } else {
            PropagatedContext.empty().plus(new Marker(threadContext)).propagate(block)
        }
    }

    static boolean isBound() {
        try {
            PropagatedContext.get()
            return true
        } catch (IllegalStateException ignore) {
            return false
        }
    }

    static String currentMarker() {
        return PropagatedContext.getOrEmpty().find(Marker).map(Marker::value).orElse("none")
    }

    static record Marker(String value) implements PropagatedContextElement {
    }

    static class RecordingListener implements EntityEventListener<Object> {
        final List<String> pre = []
        final List<String> post = []
        final List<Boolean> preBound = []
        final List<Boolean> postBound = []

        @Override
        boolean prePersist(EntityEventContext<Object> context) {
            pre << currentMarker()
            preBound << isBound()
            return true
        }

        @Override
        void postPersist(EntityEventContext<Object> context) {
            post << currentMarker()
            postBound << isBound()
        }
    }

    static class TestEntityOperations extends AbstractReactiveEntityOperations<OperationContext, DevSchemaAuthor, RuntimeException> {

        TestEntityOperations(EntityEventListener<Object> listener, DevSchemaAuthor entity) {
            super(new OperationContext(AnnotationMetadata.EMPTY_METADATA, Object), null, ConversionService.SHARED, listener, ENTITY, entity, true)
        }

        @Override
        protected void cascadePre(Relation.Cascade cascadeType) {
        }

        @Override
        protected void cascadePost(Relation.Cascade cascadeType) {
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
        }

        @Override
        protected void execute() throws RuntimeException {
        }
    }

    static class TestEntitiesOperations extends AbstractReactiveEntitiesOperations<OperationContext, DevSchemaAuthor, RuntimeException> {

        TestEntitiesOperations(EntityEventListener<Object> listener, List<DevSchemaAuthor> entities) {
            super(new OperationContext(AnnotationMetadata.EMPTY_METADATA, Object), null, ConversionService.SHARED, listener, ENTITY, entities, true)
        }

        @Override
        protected void cascadePre(Relation.Cascade cascadeType) {
        }

        @Override
        protected void cascadePost(Relation.Cascade cascadeType) {
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
        }

        @Override
        protected void execute() throws RuntimeException {
        }
    }
}
