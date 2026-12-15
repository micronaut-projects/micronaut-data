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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Queues one listener's callbacks for sequential delivery on a shared executor.
 *
 * <p>No thread is held while the queue is idle. The first callback queued while idle submits one
 * drain task to the executor; that task runs the accepted callbacks in queue order, outside this
 * object's monitor, until the queue is empty. At most one drain task is active at a time, so the
 * callbacks of one listener never run concurrently. Queue admission, replacement and removal share
 * that monitor. Callers supply data processing and reconciliation callbacks and filter out
 * notifications that should no longer be delivered.</p>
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
 * an error, or an executor that rejects the drain task, closes the queue and discards remaining
 * work.</p>
 */
@Internal
public class ChangeNotificationQueue {
    private static final Logger LOG = LoggerFactory.getLogger(ChangeNotificationQueue.class);

    private final Queue<Runnable> queue = new ArrayDeque<>();
    /** Signals that processing has finished after admission closed, regardless of callback success. */
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private final String name;
    private final int capacity;
    private final Executor executor;
    /** A drain task has been submitted and has not finished yet. */
    private boolean draining;
    /** Closes admission; any callbacks left in the queue are delivered before processing ends. */
    private boolean shutdown;
    /** A reconciliation callback is waiting in the queue, rather than already running. */
    private boolean invalidationPending;

    /**
     * Creates an empty queue. Nothing is submitted to the executor until a callback is queued.
     *
     * @param name     descriptive name for this listener, given to the executor thread while it drains the queue
     * @param capacity limit for waiting notifications, excluding the running callback
     * @param executor runs the drain task; it can be shared between listeners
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
    public synchronized void enqueue(Runnable command, Runnable reconcile) {
        if (shutdown || invalidationPending) {
            return;
        }
        if (queue.size() >= capacity) {
            enqueueInvalidation(reconcile);
        } else {
            addToQueue(command);
        }
    }

    /**
     * Replaces all waiting work, including a queued reconciliation callback, with the supplied callback.
     * A running callback finishes first. Ignored once admission is closed.
     *
     * @param reconcile reconciliation covering discarded notifications
     */
    public synchronized void enqueueInvalidation(Runnable reconcile) {
        if (shutdown) {
            return;
        }
        queue.clear();
        invalidationPending = true;
        addToQueue(reconcile);
    }

    /**
     * Replaces waiting work with one final callback and closes admission. A running callback
     * finishes first, then this callback is delivered and processing ends. Calling {@link #stop()}
     * before delivery discards it. Ignored if admission is already closed.
     *
     * @param command final listener notification
     */
    public synchronized void enqueueFinal(Runnable command) {
        if (shutdown) {
            return;
        }
        discardPending();
        shutdown = true;
        addToQueue(command);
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
     * Stops admission and discards waiting work. Running work is not interrupted.
     * Repeated calls are safe. If no callback is running, completion is immediate.
     *
     * @return a read-only stage completed normally after processing finishes
     */
    public synchronized CompletionStage<Void> stop() {
        shutdown = true;
        discardPending();
        if (!draining) {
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

    private synchronized void addToQueue(Runnable command) {
        Objects.requireNonNull(command);
        queue.add(command);
        if (draining) {
            return;
        }
        draining = true;
        try {
            executor.execute(this::drain);
        } catch (RejectedExecutionException e) {
            draining = false;
            close();
            LOG.error("Change notification executor rejected processing for listener [{}]; the queue is closed", name, e);
        }
    }

    /**
     * Runs queued callbacks until the queue is empty. The executor thread carries this queue's
     * name while draining, so thread dumps and logs identify the listener.
     */
    private void drain() {
        Thread thread = Thread.currentThread();
        String previousName = thread.getName();
        thread.setName(name);
        try {
            drainQueue();
        } finally {
            thread.setName(previousName);
        }
    }

    private void drainQueue() {
        while (true) {
            Runnable command;
            synchronized (this) {
                command = queue.poll();
                if (command == null) {
                    draining = false;
                    if (shutdown) {
                        completion.complete(null);
                    }
                    return;
                }
                invalidationPending = false;
            }
            try {
                command.run();
            } catch (RuntimeException failure) {
                LOG.error("Error processing change notification for listener [{}]", name, failure);
            } catch (Error error) {
                synchronized (this) {
                    draining = false;
                    close();
                }
                throw error;
            }
        }
    }

    /** Closes admission, discards waiting work, and completes processing. Callers hold the monitor. */
    private void close() {
        shutdown = true;
        discardPending();
        completion.complete(null);
    }
}
