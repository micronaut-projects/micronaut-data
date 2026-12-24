package io.micronaut.data.runtime.operations

import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextElement
import io.micronaut.data.operations.reactive.ReactorReactiveRepositoryOperations
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.atomic.AtomicBoolean

class ReactorToAsyncOperationsAdaptorSpec extends Specification {

    void "what is chained to an operation has the context of the caller"() {
        given:
        def operations = adaptor(Mono.just("found").delayElement(Duration.ofMillis(50)))

        when:
        def caller = Thread.currentThread()
        def seen = PropagatedContext.empty().plus(new Caller("one")).propagate({
            operations.findOne(String, 1).thenCompose { first ->
                assert Thread.currentThread() != caller
                operations.findOne(String, 2)
            }.thenApply { second -> PropagatedContext.getOrEmpty().find(Caller).map { it.name }.orElse(null) }
        } as java.util.function.Supplier<CompletionStage<String>>).toCompletableFuture().join()

        then:
        seen == "one"
    }

    void "a failure reaches what is chained with the context of the caller"() {
        given:
        def operations = adaptor(Mono.delay(Duration.ofMillis(50)).then(Mono.error(new IllegalStateException("failed"))))
        String seen = null

        when:
        PropagatedContext.empty().plus(new Caller("one")).propagate({
            operations.findOne(String, 1).whenComplete { value, failure ->
                seen = PropagatedContext.getOrEmpty().find(Caller).map { it.name }.orElse(null)
            }
        } as java.util.function.Supplier<CompletionStage<String>>).toCompletableFuture().join()

        then:
        def e = thrown(CompletionException)
        e.cause instanceof IllegalStateException
        seen == "one"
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
}
