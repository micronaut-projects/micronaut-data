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
package io.micronaut.data.jdbc.notification

import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ChangeNotificationQueueSpec extends Specification {

    void "reaching the limit replaces waiting data and coalesces until the refresh starts"() {
        given:
        def executor = new ChangeNotificationQueue('overflow', 2, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def refreshing = new CountDownLatch(1)
        def releaseRefresh = new CountDownLatch(1)
        def completed = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<String>()
        submit(executor, { started.countDown(); assert release.await(5, TimeUnit.SECONDS) })
        assert started.await(5, TimeUnit.SECONDS)
        Runnable refresh = {
            delivered.add('refresh')
            refreshing.countDown()
            assert releaseRefresh.await(5, TimeUnit.SECONDS)
        }

        when:
        executor.enqueue({ delivered.add('discarded-1') }, refresh)
        executor.enqueue({ delivered.add('discarded-2') }, refresh)
        executor.enqueue({ delivered.add('discarded-3') }, refresh)
        20.times {
            executor.enqueue({ delivered.add('discarded-later') }, {
                delivered.add('unexpected-replacement-refresh')
                refreshing.countDown()
            })
        }
        release.countDown()

        then:
        refreshing.await(5, TimeUnit.SECONDS)
        delivered == ['refresh']

        when:
        executor.enqueue({ delivered.add('after-refresh-start'); completed.countDown() }, refresh)
        releaseRefresh.countDown()

        then:
        completed.await(5, TimeUnit.SECONDS)
        delivered == ['refresh', 'after-refresh-start']

        cleanup:
        release.countDown()
        releaseRefresh.countDown()
        executor.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "queues up to the capacity before replacing waiting data (capacity #capacity)"() {
        given:
        def queue = new ChangeNotificationQueue('capacity-' + capacity, capacity, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def completed = new CountDownLatch(capacity)
        def delivered = new CopyOnWriteArrayList<String>()
        submit(queue, { started.countDown(); assert release.await(5, TimeUnit.SECONDS) })
        assert started.await(5, TimeUnit.SECONDS)

        when:
        capacity.times { int i ->
            queue.enqueue({ delivered.add('data-' + i); completed.countDown() }, { delivered.add('refresh') })
        }
        release.countDown()

        then:
        completed.await(5, TimeUnit.SECONDS)
        delivered == (0..<capacity).collect { 'data-' + it }

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)

        where:
        capacity << [1, 2, 5]
    }

    void "one submission over the capacity replaces waiting data (capacity #capacity)"() {
        given:
        def queue = new ChangeNotificationQueue('overflow-' + capacity, capacity, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def refreshed = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<String>()
        submit(queue, { started.countDown(); assert release.await(5, TimeUnit.SECONDS) })
        assert started.await(5, TimeUnit.SECONDS)

        when:
        (capacity + 1).times { int i ->
            queue.enqueue({ delivered.add('data-' + i) }, { delivered.add('refresh'); refreshed.countDown() })
        }
        release.countDown()

        then:
        refreshed.await(5, TimeUnit.SECONDS)
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        delivered == ['refresh']

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)

        where:
        capacity << [1, 2, 5]
    }

    void "terminal delivery replaces queued refresh and ignores further submissions"() {
        given:
        def executor = new ChangeNotificationQueue('terminal', 2, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<String>()
        submit(executor, {
            started.countDown()
            assert release.await(5, TimeUnit.SECONDS)
            delivered.add('running')
        })
        assert started.await(5, TimeUnit.SECONDS)
        executor.enqueueInvalidation({ delivered.add('refresh') })

        when:
        executor.enqueueFinal({ delivered.add('terminated') })
        executor.enqueue({ delivered.add('late-data') }, { delivered.add('late-refresh') })
        executor.enqueueInvalidation({ delivered.add('late-invalidation') })
        executor.enqueueFinal({ delivered.add('late-terminal') })

        then:
        noExceptionThrown()
        delivered.empty

        when:
        release.countDown()
        executor.completion().toCompletableFuture().get(5, TimeUnit.SECONDS)

        then:
        delivered == ['running', 'terminated']
        executor.stopped

        cleanup:
        release.countDown()
        executor.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "discarding waiting work allows fresh data from a replacement registration"() {
        given:
        def executor = new ChangeNotificationQueue('replacement', 2, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def completed = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<String>()
        submit(executor, { started.countDown(); assert release.await(5, TimeUnit.SECONDS) })
        assert started.await(5, TimeUnit.SECONDS)
        executor.enqueueInvalidation({ delivered.add('old-refresh') })

        when:
        executor.discardPending()
        executor.enqueue({ delivered.add('replacement'); completed.countDown() }, { delivered.add('new-refresh') })
        release.countDown()

        then:
        completed.await(5, TimeUnit.SECONDS)
        delivered == ['replacement']

        cleanup:
        release.countDown()
        executor.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "does not expose submission futures or executor configuration"() {
        expect:
        !Executor.isAssignableFrom(ChangeNotificationQueue)
        !ExecutorService.isAssignableFrom(ChangeNotificationQueue)
        !ChangeNotificationQueue.methods.any { it.name == 'enqueue' && it.parameterCount == 1 }
        !ChangeNotificationQueue.methods*.name.any {
            it in ['execute', 'submit', 'getQueue', 'setCorePoolSize', 'setMaximumPoolSize', 'setThreadFactory', 'setRejectedExecutionHandler']
        }
    }

    void "stops even if never used"() {
        given:
        def queue = new ChangeNotificationQueue('unused-listener', 2, TestListenerExecutor.INSTANCE)
        def delivered = new CopyOnWriteArrayList<String>()

        expect:
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null

        when:
        queue.enqueue({ delivered.add('data') }, { delivered.add('refresh') })
        queue.enqueueInvalidation({ delivered.add('invalidation') })
        queue.enqueueFinal({ delivered.add('terminal') })

        then:
        noExceptionThrown()
        queue.completion().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        delivered.empty
    }

    void "processes notifications FIFO on one executor thread named after the listener below the limit"() {
        given:
        def drained = new CountDownLatch(1)
        def queue = new ChangeNotificationQueue('listener-order', 3, { Runnable task ->
            TestListenerExecutor.INSTANCE.execute {
                task.run()
                drained.countDown()
            }
        } as Executor)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def completed = new CountDownLatch(3)
        def delivered = new CopyOnWriteArrayList<Integer>()
        def threads = new CopyOnWriteArrayList<Thread>()
        def names = new CopyOnWriteArrayList<String>()
        submit(queue, {
            threads.add(Thread.currentThread())
            names.add(Thread.currentThread().name)
            started.countDown()
            assert release.await(5, TimeUnit.SECONDS)
            delivered.add(1)
            completed.countDown()
        })
        assert started.await(5, TimeUnit.SECONDS)
        [2, 3].each { int id ->
            submit(queue, {
                threads.add(Thread.currentThread())
                names.add(Thread.currentThread().name)
                delivered.add(id)
                completed.countDown()
            })
        }

        expect:
        delivered.empty

        when:
        release.countDown()

        then:
        completed.await(5, TimeUnit.SECONDS)
        delivered == [1, 2, 3]
        threads.toSet().size() == 1
        threads.first() != Thread.currentThread()
        names.toSet() == ['listener-order'] as Set
        drained.await(5, TimeUnit.SECONDS)
        threads.first().name != 'listener-order'

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "stop discards waiting work and waits without interrupting a running callback (final queued: #finalQueued)"() {
        given:
        def queue = new ChangeNotificationQueue('listener-close', 2, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<Integer>()
        submit(queue, {
            started.countDown()
            assert release.await(5, TimeUnit.SECONDS)
            assert !Thread.currentThread().interrupted
            delivered.add(1)
        })
        assert started.await(5, TimeUnit.SECONDS)
        if (finalQueued) {
            queue.enqueueFinal({ delivered.add(2) })
        } else {
            submit(queue, { delivered.add(2) })
        }

        when:
        def completion = queue.stop().toCompletableFuture()

        then:
        !completion.done

        when:
        queue.stop().toCompletableFuture().complete(null)

        then:
        !completion.done

        when:
        release.countDown()
        completion.get(5, TimeUnit.SECONDS)

        then:
        delivered == [1]
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)

        where:
        finalQueued << [false, true]
    }

    void "different listeners can process callbacks concurrently"() {
        given:
        def first = new ChangeNotificationQueue('first-listener', 1, TestListenerExecutor.INSTANCE)
        def second = new ChangeNotificationQueue('second-listener', 1, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(2)
        def release = new CountDownLatch(1)
        def threads = new CopyOnWriteArrayList<Thread>()
        Runnable action = {
            threads.add(Thread.currentThread())
            started.countDown()
            assert release.await(5, TimeUnit.SECONDS)
        }

        when:
        submit(first, action)
        submit(second, action)

        then:
        started.await(5, TimeUnit.SECONDS)
        threads.toSet().size() == 2

        cleanup:
        release.countDown()
        first.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
        second.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "a runtime exception does not strand later work"() {
        given:
        def queue = new ChangeNotificationQueue('listener-failure', 3, TestListenerExecutor.INSTANCE)
        def failed = new CountDownLatch(1)
        def completed = new CountDownLatch(1)
        when:
        submit(queue, {
            failed.countDown()
            throw new IllegalStateException('callback failed')
        })
        submit(queue, { completed.countDown() })

        then:
        completed.await(5, TimeUnit.SECONDS)
        failed.await(5, TimeUnit.SECONDS)

        cleanup:
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)

    }

    void "an error closes the queue, discards waiting callbacks and reaches the executor"() {
        given:
        def uncaught = new AtomicReference<Throwable>()
        def reported = new CountDownLatch(1)
        Executor executor = { Runnable task ->
            Thread.start {
                try {
                    task.run()
                } catch (Throwable error) {
                    uncaught.set(error)
                    reported.countDown()
                }
            }
        } as Executor
        def queue = new ChangeNotificationQueue('listener-error', 3, executor)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<String>()
        def failure = new AssertionError('fatal callback failure')
        submit(queue, {
            started.countDown()
            assert release.await(5, TimeUnit.SECONDS)
            throw failure
        })
        assert started.await(5, TimeUnit.SECONDS)
        submit(queue, { delivered.add('queued') })

        when:
        release.countDown()
        queue.completion().toCompletableFuture().get(5, TimeUnit.SECONDS)
        assert reported.await(5, TimeUnit.SECONDS)
        submit(queue, { delivered.add('late') })

        then:
        queue.stopped
        uncaught.get().is(failure)
        delivered.empty

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "an idle queue holds no executor thread and submits one drain task per busy period"() {
        given:
        def pool = TestListenerExecutor.INSTANCE
        def submissions = new AtomicInteger()
        Executor executor = { Runnable task -> submissions.incrementAndGet(); pool.execute(task) } as Executor
        def queue = new ChangeNotificationQueue('listener-idle', 10, executor)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def firstBatch = new CountDownLatch(4)
        def secondBatch = new CountDownLatch(1)

        expect:
        submissions.get() == 0

        when:
        submit(queue, { started.countDown(); assert release.await(5, TimeUnit.SECONDS); firstBatch.countDown() })
        assert started.await(5, TimeUnit.SECONDS)
        3.times { submit(queue, { firstBatch.countDown() }) }
        release.countDown()

        then:
        firstBatch.await(5, TimeUnit.SECONDS)
        submissions.get() == 1

        when:
        awaitIdle(queue)
        submit(queue, { secondBatch.countDown() })

        then:
        secondBatch.await(5, TimeUnit.SECONDS)
        submissions.get() == 2

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "listeners sharing one single-thread executor still deliver every callback in order"() {
        given:
        def pool = Executors.newSingleThreadExecutor()
        def first = new ChangeNotificationQueue('first-shared', 100, pool)
        def second = new ChangeNotificationQueue('second-shared', 100, pool)
        def delivered = new CopyOnWriteArrayList<String>()
        def completed = new CountDownLatch(100)

        when:
        50.times { int i ->
            first.enqueue({ delivered.add('first-' + i); completed.countDown() }, { delivered.add('refresh') })
            second.enqueue({ delivered.add('second-' + i); completed.countDown() }, { delivered.add('refresh') })
        }

        then:
        completed.await(5, TimeUnit.SECONDS)
        delivered.findAll { it.startsWith('first-') } == (0..<50).collect { 'first-' + it }
        delivered.findAll { it.startsWith('second-') } == (0..<50).collect { 'second-' + it }

        cleanup:
        first.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
        second.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
        pool.shutdown()
    }

    void "a rejected drain task keeps the work queued until a later submission is accepted"() {
        given:
        def accept = new AtomicReference<Boolean>(false)
        def threads = new AtomicInteger()
        Executor executor = { Runnable task ->
            if (!accept.get()) {
                throw new RejectedExecutionException('saturated')
            }
            threads.incrementAndGet()
            TestListenerExecutor.INSTANCE.execute(task)
        } as Executor
        def queue = new ChangeNotificationQueue('listener-rejected', 5, executor)
        def delivered = new CopyOnWriteArrayList<String>()
        def completed = new CountDownLatch(2)

        when:
        submit(queue, { delivered.add('first'); completed.countDown() })

        then:
        noExceptionThrown()
        delivered.empty
        threads.get() == 0
        !queue.stopped

        when:
        accept.set(true)
        submit(queue, { delivered.add('second'); completed.countDown() })

        then:
        completed.await(5, TimeUnit.SECONDS)
        delivered == ['first', 'second']

        cleanup:
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "a rejected reconciliation is retried by data that it already covers"() {
        given:
        def accept = new AtomicReference<Boolean>(false)
        def release = new AtomicBoolean()
        def accepted = new LinkedBlockingQueue<Runnable>()
        Executor executor = { Runnable task ->
            if (!accept.get()) {
                throw new RejectedExecutionException('saturated')
            }
            synchronized (accepted) {
                if (!release.get()) {
                    // hold accepted drains so the reconciliation is still pending when the data arrives
                    accepted.add(task)
                    return
                }
            }
            TestListenerExecutor.INSTANCE.execute(task)
        } as Executor
        def queue = new ChangeNotificationQueue('listener-rejected-refresh', 2, executor)
        def delivered = new CopyOnWriteArrayList<String>()
        def refreshed = new CountDownLatch(1)
        queue.enqueueInvalidation({ delivered.add('refresh'); refreshed.countDown() })

        when:
        accept.set(true)
        queue.enqueue({ delivered.add('covered-data') }, { delivered.add('other-refresh') })
        synchronized (accepted) {
            release.set(true)
        }
        accepted.each { TestListenerExecutor.INSTANCE.execute(it) }

        then:
        refreshed.await(5, TimeUnit.SECONDS)
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        delivered == ['refresh']
    }

    void "a rejected final callback is delivered once the executor accepts tasks again"() {
        given:
        def accept = new AtomicReference<Boolean>(false)
        Executor executor = { Runnable task ->
            if (!accept.get()) {
                throw new RejectedExecutionException('saturated')
            }
            TestListenerExecutor.INSTANCE.execute(task)
        } as Executor
        def queue = new ChangeNotificationQueue('listener-rejected-final', 2, executor)
        def delivered = new CopyOnWriteArrayList<String>()

        when:
        queue.enqueueFinal({ delivered.add('terminated') })

        then:
        queue.stopped
        delivered.empty
        !queue.completion().toCompletableFuture().done

        when:
        accept.set(true)

        then:
        queue.completion().toCompletableFuture().get(10, TimeUnit.SECONDS) == null
        delivered == ['terminated']
    }

    void "an inline continuation on the next worker does not let the previous worker keep draining"() {
        given:
        def calls = new AtomicInteger()
        def nextWorkerWentInline = new CountDownLatch(1)
        Executor executor = { Runnable task ->
            switch (calls.incrementAndGet()) {
                case 2:
                    // First handoff: asynchronous, and this worker stays in execute() until the
                    // next worker has run its own continuation inline.
                    new Thread(task).start()
                    assert nextWorkerWentInline.await(5, TimeUnit.SECONDS)
                    break
                case 3:
                    task.run()
                    nextWorkerWentInline.countDown()
                    break
                default:
                    new Thread(task).start()
            }
        } as Executor
        int total = ChangeNotificationQueue.MAX_CALLBACKS_PER_DRAIN * 4
        def queue = new ChangeNotificationQueue('listener-handoff', total + 1, executor)
        def active = new AtomicInteger()
        def overlaps = new AtomicInteger()
        def delivered = new CopyOnWriteArrayList<Integer>()
        def completed = new CountDownLatch(total)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        submit(queue, { started.countDown(); assert release.await(5, TimeUnit.SECONDS) })
        assert started.await(5, TimeUnit.SECONDS)
        total.times { int i ->
            submit(queue, {
                if (active.incrementAndGet() > 1) {
                    overlaps.incrementAndGet()
                }
                Thread.sleep(1)
                delivered.add(i)
                active.decrementAndGet()
                completed.countDown()
            })
        }

        when:
        release.countDown()

        then:
        completed.await(20, TimeUnit.SECONDS)
        overlaps.get() == 0
        delivered == (0..<total).toList()

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "continuations run inline by the executor do not grow the stack"() {
        given:
        def queue = new ChangeNotificationQueue('listener-inline-batches', 10, { Runnable task -> task.run() } as Executor)
        def depths = new CopyOnWriteArrayList<Integer>()
        def runs = new AtomicInteger()
        int total = ChangeNotificationQueue.MAX_CALLBACKS_PER_DRAIN * 20
        Runnable replenish
        replenish = {
            depths.add(Thread.currentThread().stackTrace.length)
            if (runs.incrementAndGet() < total) {
                submit(queue, replenish)
            }
        }

        when:
        submit(queue, replenish)

        then:
        runs.get() == total
        depths.max() - depths.min() < 20

        cleanup:
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "stop completes at once when the drain task is still waiting for an executor thread"() {
        given:
        List<Runnable> waiting = []
        def queue = new ChangeNotificationQueue('listener-waiting', 2, { Runnable task -> waiting.add(task) } as Executor)
        def delivered = new CopyOnWriteArrayList<String>()
        submit(queue, { delivered.add('data') })

        expect:
        waiting.size() == 1

        when:
        def completion = queue.stop().toCompletableFuture()

        then:
        completion.done

        when:
        waiting.remove(0).run()

        then:
        delivered.empty
    }

    void "an executor that runs the drain inline does not hold the queue monitor during callbacks"() {
        given:
        def queue = new ChangeNotificationQueue('listener-inline', 2, { Runnable task -> task.run() } as Executor)
        def stoppedDuringCallback = new AtomicReference<Boolean>()

        when:
        submit(queue, {
            def stopped = new CountDownLatch(1)
            Thread.start { queue.stop(); stopped.countDown() }
            stoppedDuringCallback.set(stopped.await(5, TimeUnit.SECONDS))
        })

        then:
        stoppedDuringCallback.get()
        queue.stopped
        queue.completion().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
    }

    void "a continuously replenished listener does not monopolize a shared single worker"() {
        given:
        def pool = Executors.newSingleThreadExecutor()
        def busy = new ChangeNotificationQueue('busy-listener', 10, pool)
        def other = new ChangeNotificationQueue('other-listener', 10, pool)
        def busyRuns = new AtomicInteger()
        def otherSawBusyRuns = new AtomicInteger(-1)
        def otherDelivered = new CountDownLatch(1)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        Runnable replenish
        replenish = {
            if (busyRuns.incrementAndGet() == 1) {
                started.countDown()
                assert release.await(5, TimeUnit.SECONDS)
            }
            if (otherSawBusyRuns.get() < 0 && busyRuns.get() < 10_000) {
                submit(busy, replenish)
            }
        }

        when:
        submit(busy, replenish)
        assert started.await(5, TimeUnit.SECONDS)
        // The other listener's drain is queued behind the running busy batch before it continues.
        submit(other, { otherSawBusyRuns.set(busyRuns.get()); otherDelivered.countDown() })
        release.countDown()

        then:
        otherDelivered.await(5, TimeUnit.SECONDS)
        otherSawBusyRuns.get() == ChangeNotificationQueue.MAX_CALLBACKS_PER_DRAIN

        cleanup:
        release.countDown()
        busy.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
        other.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
        pool.shutdown()
    }

    void "a final callback can stop its own worker without waiting on itself"() {
        given:
        def queue = new ChangeNotificationQueue('terminal-listener', 1, TestListenerExecutor.INSTANCE)
        def started = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def completed = new CountDownLatch(1)
        def delivered = new CopyOnWriteArrayList<Integer>()
        submit(queue, {
            started.countDown()
            assert release.await(5, TimeUnit.SECONDS)
            def termination = queue.stop().toCompletableFuture()
            assert !termination.done
            delivered.add(1)
            completed.countDown()
        })
        assert started.await(5, TimeUnit.SECONDS)
        submit(queue, { delivered.add(2) })

        when:
        release.countDown()

        then:
        completed.await(5, TimeUnit.SECONDS)
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        delivered == [1]

        cleanup:
        release.countDown()
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    void "an idle worker wakes and terminates on shutdown"() {
        given:
        def queue = new ChangeNotificationQueue('idle-listener', 1, TestListenerExecutor.INSTANCE)
        def completed = new CountDownLatch(1)
        submit(queue, { completed.countDown() })
        assert completed.await(5, TimeUnit.SECONDS)

        when:
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)

        then:
        queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
    }

    void "concurrent admission and shutdown never leave an idle worker waiting forever"() {
        expect:
        30.times {
            def queue = new ChangeNotificationQueue('shutdown-race', 100, TestListenerExecutor.INSTANCE)
            def release = new CountDownLatch(1)
            def failure = new AtomicReference<Throwable>()
            def producer = Thread.start {
                produceNotifications(queue, release, failure)
            }
            release.countDown()
            queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS)
            producer.join(5000)
            assert !producer.alive
            assert failure.get() == null
            assert queue.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        }
    }

    private static void produceNotifications(ChangeNotificationQueue queue,
                                             CountDownLatch release,
                                             AtomicReference<Throwable> failure) {
        try {
            release.await()
            100.times { submit(queue, {}) }
        } catch (Throwable e) {
            failure.set(e)
        }
    }

    private static void awaitIdle(ChangeNotificationQueue queue) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            boolean draining
            synchronized (queue) {
                draining = queue.@draining
            }
            if (!draining) {
                return
            }
            assert System.nanoTime() < deadline
            Thread.sleep(5)
        }
    }

    // These lifecycle tests use the same action for data delivery and reconciliation.
    private static void submit(ChangeNotificationQueue executor, Runnable action) {
        executor.enqueue(action, action)
    }
}
