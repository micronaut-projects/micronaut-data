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
package io.micronaut.data.jdbc.notification;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Queues one listener's callbacks for sequential delivery on a shared executor.
 *
 * <p>No thread is held while the queue is idle. The first callback queued while idle submits one
 * drain task to the executor; that task runs accepted callbacks in queue order, outside this
 * object's monitor. At most one drain task is active at a time, so the callbacks of one listener
 * never run concurrently. A drain task runs a bounded number of callbacks and then submits a new
 * task for the rest, so a busy listener cannot monopolize a shared worker. The executor is always
 * called outside the monitor, so an executor that runs the task in the calling thread cannot run
 * listener code while the monitor is held, and a continuation that such an executor runs inline is
 * processed iteratively rather than recursively. If the executor rejects a drain task, for example
 * while saturated, the work stays queued and one delayed retry with backoff resubmits it, so even a
 * final callback is delivered once the executor recovers; no listener code runs outside the executor.
 * Queue admission, replacement and removal share the monitor. Callers supply data processing and
 * reconciliation callbacks and filter out notifications that should no longer be delivered.</p>
 *
 * <p>Data fills the queue up to its limit. The next data submission to a full queue replaces the
 * waiting data and that submission with one reconciliation callback. Further data submissions
 * are ignored while that callback is queued.
 * Once it starts, new data submissions can be queued normally.</p>
 *
 * <p>{@link #enqueueFinal(Runnable)} replaces waiting work with one callback and closes admission;
 * processing ends after delivering it. {@link #stop()} closes admission and discards all waiting
 * work, including a queued final callback. Neither operation interrupts a running callback.
 * Subsequent submissions are ignored. Runtime exceptions are logged and processing continues;
 * an error closes the queue, discards remaining work and propagates to the executor.</p>
 */
@Internal
public class ChangeNotificationQueue {
    /** Callbacks one drain task runs before it hands the rest to a new task. */
    static final int MAX_CALLBACKS_PER_DRAIN = 64;
    /** First delay before resubmitting a rejected drain task; doubled per consecutive rejection. */
    static final long RETRY_DELAY_MILLIS = 100;
    private static final int MAX_RETRY_BACKOFF_STEPS = 7;

    private static final Logger LOG = LoggerFactory.getLogger(ChangeNotificationQueue.class);
    @SuppressWarnings("UnnecessaryLambda") // shared no-op returned when no drain needs starting
    private static final Runnable NO_SUBMISSION = () -> { };

    private final Queue<Runnable> queue = new ArrayDeque<>();
    /** Signals that processing has finished after admission closed, regardless of callback success. */
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private final String name;
    private final int capacity;
    private final Executor executor;
    /** Starts a drain once the caller has released its own locks. */
    private final Runnable submission = this::submitDrain;
    /** A drain task has been submitted and has not finished yet; it may still be waiting for a worker. */
    private boolean draining;
    /** A callback has been taken from the queue and is running. */
    private boolean running;
    /** The thread currently running a drain task, used to detect continuations the executor runs inline. */
    private @Nullable Thread drainThread;
    /**
     * The thread whose own handoff the executor ran inline. Scoped to that thread so a continuation
     * that another worker runs inline after an asynchronous handoff is never mistaken for it.
     */
    private @Nullable Thread inlineContinuation;
    /** A delayed retry of a rejected drain task is pending. */
    private boolean retryScheduled;
    /** Consecutive rejections, for the retry backoff. */
    private int rejections;
    /** Closes admission; any callbacks left in the queue are delivered before processing ends. */
    private boolean shutdown;
    /** A reconciliation callback is waiting in the queue, rather than already running. */
    private boolean invalidationPending;

    /**
     * Creates an empty queue. Nothing is submitted to the executor until a callback is queued.
     *
     * @param name     descriptive name for this listener, given to the executor thread while it drains the queue
     * @param capacity limit for waiting notifications, excluding the running callback
     * @param executor runs the drain tasks; it can be shared between listeners
     * @throws IllegalArgumentException if {@code capacity} is less than one
     */
    public ChangeNotificationQueue(String name, int capacity, Executor executor) {
        this.name = Objects.requireNonNull(name);
        this.executor = Objects.requireNonNull(executor);
        if (capacity < 1) {
            throw new IllegalArgumentException("Notification queue capacity must be positive");
        }
        this.capacity = capacity;
    }

    /**
     * Queues data processing while the queue has a free slot, including the last one. A submission
     * to a full queue instead replaces waiting data with a reconciliation callback. If a
     * reconciliation callback is already queued, both supplied callbacks are ignored and the queued
     * callback is retained. New data can be queued once it starts running.
     * Submissions are ignored once admission is closed.
     *
     * @param command   data notification processing
     * @param reconcile reconciliation covering all discarded notifications
     */
    public void enqueue(Runnable command, Runnable reconcile) {
        admit(command, reconcile).run();
    }

    /**
     * Admits data like {@link #enqueue(Runnable, Runnable)} but leaves starting the drain to the
     * caller. Callers that admit while holding their own lock run the returned action after
     * releasing it, so an executor that runs tasks inline never invokes a listener under that lock.
     *
     * @param command   data notification processing
     * @param reconcile reconciliation covering all discarded notifications
     * @return the action that starts processing, a no-op if processing is already scheduled
     */
    public Runnable admit(Runnable command, Runnable reconcile) {
        synchronized (this) {
            if (shutdown) {
                return NO_SUBMISSION;
            }
            if (invalidationPending) {
                // The queued reconciliation covers this data; retry its drain if the executor rejected it.
                if (draining) {
                    return NO_SUBMISSION;
                }
                draining = true;
                return submission;
            }
            if (queue.size() >= capacity) {
                return submission(replaceWithInvalidation(reconcile));
            }
            return submission(addToQueue(command));
        }
    }

    /**
     * Replaces all waiting work, including a queued reconciliation callback, with the supplied callback.
     * A running callback finishes first. Ignored once admission is closed.
     *
     * @param reconcile reconciliation covering discarded notifications
     */
    public void enqueueInvalidation(Runnable reconcile) {
        admitInvalidation(reconcile).run();
    }

    /**
     * Admits a reconciliation like {@link #enqueueInvalidation(Runnable)} but leaves starting the
     * drain to the caller, as {@link #admit(Runnable, Runnable)} does.
     *
     * @param reconcile reconciliation covering discarded notifications
     * @return the action that starts processing, a no-op if processing is already scheduled
     */
    public synchronized Runnable admitInvalidation(Runnable reconcile) {
        if (shutdown) {
            return NO_SUBMISSION;
        }
        return submission(replaceWithInvalidation(reconcile));
    }

    /**
     * Replaces waiting work with one final callback and closes admission. A running callback
     * finishes first, then this callback is delivered and processing ends. Calling {@link #stop()}
     * before delivery discards it. Ignored if admission is already closed.
     *
     * @param command final listener notification
     */
    public void enqueueFinal(Runnable command) {
        admitFinal(command).run();
    }

    /**
     * Admits a final callback like {@link #enqueueFinal(Runnable)} but leaves starting the drain
     * to the caller, as {@link #admit(Runnable, Runnable)} does.
     *
     * @param command final listener notification
     * @return the action that starts processing, a no-op if processing is already scheduled
     */
    public synchronized Runnable admitFinal(Runnable command) {
        if (shutdown) {
            return NO_SUBMISSION;
        }
        discardPending();
        shutdown = true;
        return submission(addToQueue(command));
    }

    /**
     * Discards all waiting callbacks and clears pending reconciliation without interrupting the
     * running callback. Leaves the current admission state unchanged.
     */
    public synchronized void discardPending() {
        queue.clear();
        invalidationPending = false;
    }

    /**
     * Stops admission and discards waiting work. A running callback is not interrupted.
     * Repeated calls are safe. If no callback is running, completion is immediate, even if a
     * drain task is still waiting for an executor thread; that task then finds nothing to run.
     *
     * @return a read-only stage completed normally once no callback is running
     */
    public CompletionStage<Void> stop() {
        boolean idle;
        synchronized (this) {
            shutdown = true;
            discardPending();
            idle = !running;
        }
        if (idle) {
            completion.complete(null);
        }
        return completion.minimalCompletionStage();
    }

    /**
     * Observes completion without closing admission or discarding waiting work.
     *
     * <p>Used by tests to await final delivery or a callback error without calling {@link #stop()},
     * which could discard the callback being tested. Completion confirms that processing has ended;
     * it does not indicate that callbacks succeeded. For an unused queue, the stage remains
     * incomplete until {@link #stop()} is called.</p>
     *
     * @return a read-only stage completed normally when processing ends, including after a callback error
     */
    public CompletionStage<Void> completion() {
        return completion.minimalCompletionStage();
    }

    /**
     * Reports whether admission is closed. A callback may still be running or awaiting final
     * delivery; use {@link #completion()} to observe the end of processing.
     *
     * @return whether further submissions are ignored
     */
    public synchronized boolean isStopped() {
        return shutdown;
    }

    private Runnable submission(boolean submit) {
        return submit ? submission : NO_SUBMISSION;
    }

    /** Must hold the monitor. */
    private boolean replaceWithInvalidation(Runnable reconcile) {
        queue.clear();
        invalidationPending = true;
        return addToQueue(reconcile);
    }

    /**
     * Adds a callback while holding the monitor.
     *
     * @return whether the caller must submit a drain task after releasing the monitor
     */
    private boolean addToQueue(Runnable command) {
        Objects.requireNonNull(command);
        queue.add(command);
        if (draining) {
            return false;
        }
        draining = true;
        return true;
    }

    /**
     * Submits a drain task without holding the monitor. If the executor rejects it, the work stays
     * queued and one delayed retry is scheduled, with backoff, so queued work, including a final
     * callback, is delivered once the executor accepts tasks again. A later submission retries
     * sooner.
     *
     * @return whether the executor accepted the task
     */
    private boolean submitDrain() {
        try {
            executor.execute(this::drain);
            return true;
        } catch (RejectedExecutionException e) {
            long delay;
            synchronized (this) {
                draining = false;
                rejections = Math.min(rejections + 1, MAX_RETRY_BACKOFF_STEPS);
                if (retryScheduled) {
                    delay = -1;
                } else {
                    retryScheduled = true;
                    delay = RETRY_DELAY_MILLIS << (rejections - 1);
                }
            }
            LOG.warn("Change notification executor rejected processing for listener [{}]; retrying", name, e);
            if (delay >= 0) {
                CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS).execute(this::retryDrain);
            }
            return false;
        }
    }

    /** Resubmits a rejected drain task unless the queue has been drained, stopped or resubmitted meanwhile. */
    private void retryDrain() {
        synchronized (this) {
            retryScheduled = false;
            if (draining || queue.isEmpty()) {
                return;
            }
            draining = true;
        }
        submitDrain();
    }

    /**
     * Runs queued callbacks in batches. Between batches the work is handed to a new task so other
     * listeners get a turn; if the executor runs that task inline, this frame continues the loop
     * instead of nesting. The executor thread carries this queue's name while draining, so thread
     * dumps and logs identify the listener.
     */
    private void drain() {
        Thread thread = Thread.currentThread();
        synchronized (this) {
            if (drainThread == thread) {
                // The executor ran this thread's own continuation inline; the outer drain() frame takes it over.
                inlineContinuation = thread;
                return;
            }
            drainThread = thread;
            rejections = 0;
        }
        String previousName = thread.getName();
        thread.setName(name);
        try {
            while (drainBatch()) {
                synchronized (this) {
                    if (inlineContinuation == thread) {
                        inlineContinuation = null;
                    }
                }
                if (!submitDrain()) {
                    return;
                }
                synchronized (this) {
                    if (inlineContinuation != thread) {
                        // Handed off asynchronously: another worker owns the queue now.
                        return;
                    }
                    inlineContinuation = null;
                }
            }
        } finally {
            synchronized (this) {
                if (drainThread == thread) {
                    drainThread = null;
                }
            }
            thread.setName(previousName);
        }
    }

    /**
     * Runs up to {@link #MAX_CALLBACKS_PER_DRAIN} callbacks in queue order.
     *
     * @return whether work remains and a new drain task must be submitted
     */
    private boolean drainBatch() {
        int processed = 0;
        while (true) {
            Runnable command;
            boolean finished = false;
            synchronized (this) {
                running = false;
                if (queue.isEmpty()) {
                    draining = false;
                    finished = shutdown;
                    command = null;
                } else if (processed == MAX_CALLBACKS_PER_DRAIN) {
                    // Keep draining set so no other task starts; the caller submits the continuation.
                    return true;
                } else {
                    command = queue.remove();
                    invalidationPending = false;
                    running = true;
                }
            }
            if (command == null) {
                if (finished) {
                    completion.complete(null);
                }
                return false;
            }
            try {
                command.run();
            } catch (RuntimeException failure) {
                LOG.error("Error processing change notification for listener [{}]", name, failure);
            } catch (Error error) {
                synchronized (this) {
                    running = false;
                    draining = false;
                    shutdown = true;
                    discardPending();
                }
                completion.complete(null);
                throw error;
            }
            processed++;
        }
    }
}
