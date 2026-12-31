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
package io.micronaut.transaction.kotlin

import io.micronaut.aop.Interceptor
import io.micronaut.aop.MethodInvocationContext
import io.micronaut.core.annotation.Internal
import io.micronaut.core.async.propagation.KotlinCoroutinePropagation
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.TransactionStatus
import io.micronaut.transaction.async.AsyncUsingSyncTransactionOperations
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier
import kotlin.coroutines.Continuation
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.coroutines.resumeWithException

/**
 * Runs a transactional Kotlin suspend method with a synchronous transaction manager.
 *
 * Beginning a transaction can wait for a pooled connection, so it runs on [executor] instead of the caller's thread.
 * The method body, the commit and the rollback run in the caller's coroutine.
 *
 * @param executor The executor that begins transactions
 * @author Matthew de Detrich
 * @since 5.3.0
 */
@Internal
class SuspendSynchronousTransactionInvoker(private val executor: Executor) {

    /**
     * Invokes the intercepted suspend method in a transaction.
     *
     * @param context     The invocation context, whose last parameter is the caller's continuation
     * @param interceptor The interceptor proceeding with the invocation
     * @param operations  The transaction operations
     * @param definition  The transaction definition
     * @param C           The connection type
     * @return The result of the method or [kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED]
     */
    fun <C> invoke(
        context: MethodInvocationContext<Any, Any>,
        interceptor: Interceptor<*, *>,
        operations: AsyncUsingSyncTransactionOperations<C>,
        definition: TransactionDefinition
    ): Any? {
        val parameters = context.parameterValues
        val continuationIndex = parameters.size - 1
        @Suppress("UNCHECKED_CAST")
        val caller = parameters[continuationIndex] as Continuation<Any?>
        val propagatedContext = PropagatedContext.getOrEmpty()
        val beginMayBlock = operations.beginMayBlock(definition)
        val invocation: suspend () -> Any? = {
            val status = if (beginMayBlock) {
                beginOnExecutor(operations, definition, propagatedContext)
            } else {
                operations.begin(definition)
            }
            execute(context, interceptor, continuationIndex, operations, definition, propagatedContext, status)
        }
        val resumption = CallerResumption(caller)
        return resumption.getOrSuspend(invocation.startCoroutineUninterceptedOrReturn(resumption))
    }

    private suspend fun <C> execute(
        context: MethodInvocationContext<Any, Any>,
        interceptor: Interceptor<*, *>,
        continuationIndex: Int,
        operations: AsyncUsingSyncTransactionOperations<C>,
        definition: TransactionDefinition,
        propagatedContext: PropagatedContext,
        status: TransactionStatus<C>
    ): Any? {
        val result = try {
            val transactionContext = operations.transactionContext(propagatedContext, status)
            withContext(KotlinCoroutinePropagation.updatePropagatedContext(EmptyCoroutineContext, transactionContext)) {
                proceed(context, interceptor, continuationIndex)
            }
        } catch (e: Throwable) {
            throw complete(operations, definition, status, propagatedContext, e) ?: e
        }
        complete(operations, definition, status, propagatedContext, null)?.let { throw it }
        return result
    }

    private fun <C> complete(
        operations: AsyncUsingSyncTransactionOperations<C>,
        definition: TransactionDefinition,
        status: TransactionStatus<C>,
        propagatedContext: PropagatedContext,
        failure: Throwable?
    ): Throwable? {
        var reported: Throwable? = null
        propagatedContext.propagate(Runnable { reported = operations.complete(definition, status, failure) })
        return reported
    }

    private suspend fun proceed(context: MethodInvocationContext<Any, Any>, interceptor: Interceptor<*, *>, continuationIndex: Int): Any? =
        suspendCoroutineUninterceptedOrReturn { continuation ->
            val parameters = context.parameterValues
            val previous = parameters[continuationIndex]
            parameters[continuationIndex] = continuation
            try {
                context.proceed(interceptor)
            } finally {
                parameters[continuationIndex] = previous
            }
        }

    /**
     * Begins on the executor without interrupting it on cancellation: an interrupted virtual thread closes the
     * connection's socket. A transaction begun after the caller was cancelled is rolled back where the cancellation is
     * observed, the executor thread or the caller's, so that releasing its connection never waits behind other begins.
     */
    private suspend fun <C> beginOnExecutor(
        operations: AsyncUsingSyncTransactionOperations<C>,
        definition: TransactionDefinition,
        propagatedContext: PropagatedContext
    ): TransactionStatus<C> = suspendCancellableCoroutine { continuation ->
        executor.execute {
            val status = try {
                propagatedContext.propagate(Supplier { operations.begin(definition) })
            } catch (e: Throwable) {
                continuation.resumeWithException(e)
                return@execute
            }
            continuation.resume(status) { _, _, _ -> propagatedContext.propagate(Runnable { operations.rollback(status) }) }
        }
    }

    /**
     * Resumes the caller through its dispatcher, as a suspended intercepted method does: resuming it in place would run
     * it with the thread context of whatever resumed the method body.
     */
    private class CallerResumption(private val caller: Continuation<Any?>) : AtomicReference<Any?>(UNDECIDED), Continuation<Any?> {

        override val context: CoroutineContext
            get() = caller.context

        override fun resumeWith(result: Result<Any?>) {
            if (compareAndSet(UNDECIDED, result)) {
                return
            }
            val interceptor = caller.context[ContinuationInterceptor]
            (interceptor?.interceptContinuation(caller) ?: caller).resumeWith(result)
        }

        fun getOrSuspend(result: Any?): Any? {
            if (result !== COROUTINE_SUSPENDED || compareAndSet(UNDECIDED, SUSPENDED)) {
                return result
            }
            @Suppress("UNCHECKED_CAST")
            return (get() as Result<Any?>).getOrThrow()
        }

        private companion object {
            private val UNDECIDED = Any()
            private val SUSPENDED = Any()
        }
    }
}
