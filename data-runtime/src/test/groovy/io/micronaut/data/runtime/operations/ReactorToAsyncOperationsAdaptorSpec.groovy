package io.micronaut.data.runtime.operations

import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextElement
import io.micronaut.core.propagation.ThreadPropagatedContextElement
import io.micronaut.data.operations.reactive.ReactorReactiveRepositoryOperations
import reactor.core.publisher.Mono
import reactor.core.publisher.Sinks
import spock.lang.Specification

import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Supplier

class ReactorToAsyncOperationsAdaptorSpec extends Specification {

    void "what is chained to an operation has the context of the caller"() {
        given:
        def found = Sinks.<String> one()
        def operations = adaptor(found.asMono())
        def caller = Thread.currentThread()

        when: "the operation completes on another thread, once all is chained to it"
        def stage = PropagatedContext.empty().plus(new Caller("one")).propagate({
            operations.findOne(String, 1).thenCompose { first ->
                assert Thread.currentThread() != caller
                operations.findOne(String, 2)
            }.thenApply { second -> PropagatedContext.getOrEmpty().find(Caller).map { it.name }.orElse(null) }
        } as Supplier<CompletionStage<String>>)
        Thread.start { found.tryEmitValue("found") }

        then:
        stage.toCompletableFuture().get(10, TimeUnit.SECONDS) == "one"
    }

    void "a failure reaches what is chained with the context of the caller"() {
        given:
        def found = Sinks.<String> one()
        def operations = adaptor(found.asMono())
        String seen = null

        when:
        def stage = PropagatedContext.empty().plus(new Caller("one")).propagate({
            operations.findOne(String, 1).whenComplete { value, failure ->
                seen = PropagatedContext.getOrEmpty().find(Caller).map { it.name }.orElse(null)
            }
        } as Supplier<CompletionStage<String>>)
        Thread.start { found.tryEmitError(new IllegalStateException("failed")) }
        stage.toCompletableFuture().get(10, TimeUnit.SECONDS)

        then:
        def e = thrown(ExecutionException)
        e.cause instanceof IllegalStateException
        seen == "one"
    }

    void "a stage fails if the context of the caller cannot be restored"() {
        given:
        def found = Sinks.<String> one()
        def operations = adaptor(found.asMono())

        when:
        def stage = PropagatedContext.empty().plus(new OfOneThread(Thread.currentThread())).propagate({
            operations.findOne(String, 1)
        } as Supplier<CompletionStage<String>>)
        Thread.start { found.tryEmitValue("found") }
        stage.toCompletableFuture().get(10, TimeUnit.SECONDS)

        then:
        def e = thrown(ExecutionException)
        e.cause.message == "Not on this thread"
    }

    void "an empty result is null, and cancelling a stage cancels the operation"() {
        given:
        def cancelled = new AtomicBoolean()

        expect:
        adaptor(Mono.empty()).findOne(String, 1).toCompletableFuture().join() == null

        when:
        adaptor(Mono.never().doOnCancel { cancelled.set(true) }).findOne(String, 1).toCompletableFuture().cancel(true)

        then:
        cancelled.get()
    }

    private ReactorToAsyncOperationsAdaptor adaptor(Mono<?> result) {
        def reactive = Stub(ReactorReactiveRepositoryOperations) {
            findOne(_ as Class, _ as Object) >> result
        }
        return new ReactorToAsyncOperationsAdaptor(reactive, Runnable::run)
    }

    private static class Caller implements PropagatedContextElement {
        final String name

        Caller(String name) {
            this.name = name
        }
    }

    private static class OfOneThread implements ThreadPropagatedContextElement<Object> {
        final Thread thread

        OfOneThread(Thread thread) {
            this.thread = thread
        }

        @Override
        Object updateThreadContext() {
            if (Thread.currentThread() != thread) {
                throw new IllegalStateException("Not on this thread")
            }
            return null
        }

        @Override
        void restoreThreadContext(Object oldState) {
        }
    }
}
