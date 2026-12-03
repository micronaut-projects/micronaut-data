/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.search.document.runtime;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.OptimisticLockException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Reads the outcome of a bulk request the same way for every client library.
 *
 * @since 5.3.0
 */
@Internal
public final class BulkResponses {

    private BulkResponses() {
    }

    /**
     * Collects the ids of the indexed documents, failing when the store rejected any item. A bulk
     * request is not atomic: the {@link BulkIndexException} names every rejected item and how many
     * others were written, and carries the ids of the written ones.
     *
     * @param store The store name, for the error message
     * @param items The response items, in request order
     * @param error Reads an item's error reason, {@code null} when it succeeded
     * @param id Reads an item's document id
     * @param status Reads an item's HTTP status; a 409 is a version conflict
     * @param <I> The item type of the client library
     * @return The ids, in request order
     * @throws BulkIndexException When the store rejected some of the items
     * @throws OptimisticLockException When a rejected item conflicted with the stored document, caused by
     * the {@link BulkIndexException}
     */
    public static <I> List<String> ids(String store, List<I> items, Function<I, @Nullable String> error, Function<I, String> id, ToIntFunction<I> status) {
        return (List<String>) (List<?>) read(store, items, error, id, status, item -> null, true, false);
    }

    /**
     * Collects the ids of the documents a bulk update replaced, {@code null} for one the store does not hold
     * (HTTP 404), which an update does not create; any other rejected item fails like {@link #ids}.
     *
     * @param store The store name, for the error message
     * @param items The response items, in request order
     * @param error Reads an item's error reason, {@code null} when it succeeded
     * @param id Reads an item's document id
     * @param status Reads an item's HTTP status; a 409 is a version conflict, a 404 a missing document
     * @param <I> The item type of the client library
     * @return The ids of the updated documents, in request order
     * @throws BulkIndexException When the store rejected some of the items
     * @throws OptimisticLockException When a rejected item conflicted with the stored document, caused by
     * the {@link BulkIndexException}
     */
    public static <I> List<@Nullable String> updatedIds(String store, List<I> items, Function<I, @Nullable String> error, Function<I, String> id, ToIntFunction<I> status) {
        return updatedIds(store, items, error, id, status, item -> null, false);
    }

    /**
     * Collects the ids of the documents a bulk update replaced. When {@code versioned} is {@code false},
     * an HTTP 404 returns {@code null} because an unversioned update does not create missing documents.
     * When {@code versioned} is {@code true}, both an HTTP 404 (deleted or missing document) and a script
     * {@code noop} result fail as an {@link OptimisticLockException} caused by {@link BulkIndexException}.
     *
     * @param store The store name, for the error message
     * @param items The response items, in request order
     * @param error Reads an item's error reason, {@code null} when it succeeded
     * @param id Reads an item's document id
     * @param status Reads an item's HTTP status; a 409 is a version conflict, a 404 a missing document
     * @param result Reads an item's operation result (for example {@code "updated"} or {@code "noop"}), or {@code null}
     * @param versioned Whether this bulk update checked an expected version
     * @param <I> The item type of the client library
     * @return The ids of the updated documents, in request order
     * @throws BulkIndexException When the store rejected some of the items
     * @throws OptimisticLockException When a rejected item conflicted with the stored document or was missing in a versioned update,
     * caused by the {@link BulkIndexException}
     */
    public static <I> List<@Nullable String> updatedIds(String store, List<I> items, Function<I, @Nullable String> error, Function<I, String> id,
                                                        ToIntFunction<I> status, Function<I, @Nullable String> result, boolean versioned) {
        return read(store, items, error, id, status, result, !versioned, versioned);
    }

    /**
     * Reads which documents a bulk delete removed: {@code false} for one the store did not hold. A rejected item
     * fails like {@link #ids}, the {@link BulkIndexException} carrying the id of each removed document and
     * {@code null} for the others.
     *
     * @param store The store name, for the error message
     * @param items The response items, in request order
     * @param error Reads an item's error reason, {@code null} when it succeeded
     * @param id Reads an item's document id
     * @param status Reads an item's HTTP status; a 409 is a version conflict, a 404 a missing document
     * @param <I> The item type of the client library
     * @return Whether each document was removed, in request order
     * @throws BulkIndexException When the store rejected some of the items
     * @throws OptimisticLockException When a rejected item conflicted with the stored document
     */
    public static <I> List<Boolean> deleted(String store, List<I> items, Function<I, @Nullable String> error, Function<I, String> id, ToIntFunction<I> status) {
        List<@Nullable String> removed = read(store, items, error, id, status, item -> null, true, false);
        List<Boolean> deleted = new ArrayList<>(removed.size());
        for (String removedId : removed) {
            deleted.add(removedId != null);
        }
        return deleted;
    }

    private static <I> List<@Nullable String> read(String store, List<I> items, Function<I, @Nullable String> error, Function<I, String> id,
                                                   ToIntFunction<I> status, Function<I, @Nullable String> result,
                                                   boolean missingAllowed, boolean versioned) {
        List<@Nullable String> ids = new ArrayList<>(items.size());
        List<String> failures = new ArrayList<>();
        boolean conflict = false;
        for (int i = 0; i < items.size(); i++) {
            I item = items.get(i);
            ItemOutcome outcome = outcome(item, error, status, result, missingAllowed, versioned);
            if (outcome.failure() != null) {
                failures.add("item " + i + " (id " + id.apply(item) + "): " + outcome.failure());
                conflict |= outcome.conflict();
                ids.add(null);
            } else {
                ids.add(outcome.written() ? id.apply(item) : null);
            }
        }
        if (!failures.isEmpty()) {
            String message = store + " bulk request rejected " + failures.size() + " of " + items.size()
                + " documents, the other " + (items.size() - failures.size()) + " were written: " + String.join("; ", failures);
            BulkIndexException failure = new BulkIndexException(message, ids);
            throw conflict ? new OptimisticLockException(message, failure) : failure;
        }
        return ids;
    }

    private static <I> ItemOutcome outcome(I item, Function<I, @Nullable String> error, ToIntFunction<I> status,
                                           Function<I, @Nullable String> result, boolean missingAllowed, boolean versioned) {
        String reason = error.apply(item);
        int itemStatus = status.applyAsInt(item);
        if (missingAllowed && itemStatus == 404) {
            // an update or delete of a document the store does not hold changes nothing
            return new ItemOutcome(false, null, false);
        }
        if (reason != null) {
            return new ItemOutcome(false, reason, itemStatus == 409 || (versioned && itemStatus == 404));
        }
        if (versioned && "noop".equals(result.apply(item))) {
            return new ItemOutcome(false, "version conflict", true);
        }
        return new ItemOutcome(true, null, false);
    }

    /**
     * The failure of a bulk index sent as one write per document, which stops at the first failure. A
     * version conflict stays an {@link OptimisticLockException}, caused by the {@link BulkIndexException}.
     *
     * @param written The ids of the documents written before the failure, {@code null} for one that was not
     * @param total The number of documents of the request
     * @param cause The failure
     * @return The exception
     */
    static DataAccessException stopped(List<? extends @Nullable String> written, int total, Throwable cause) {
        List<@Nullable String> ids = new ArrayList<>(written);
        while (ids.size() < total) {
            ids.add(null);
        }
        String message = "Indexing document " + written.size() + " of " + total + " failed, the "
            + written.size() + " before it were written and the rest were not sent: " + cause.getMessage();
        BulkIndexException failure = new BulkIndexException(message, ids, cause);
        return cause instanceof OptimisticLockException ? new OptimisticLockException(message, failure) : failure;
    }

    /**
     * The {@link BulkIndexException} of a failed bulk index: the failure itself, or the cause of the
     * {@link OptimisticLockException} reporting a version conflict.
     *
     * @param failure The failure of a bulk index
     * @return The exception holding the ids of the written documents, or {@code null} for another failure
     */
    @Nullable
    public static BulkIndexException partialFailure(Throwable failure) {
        if (failure instanceof BulkIndexException bulkIndexException) {
            return bulkIndexException;
        }
        return failure instanceof OptimisticLockException && failure.getCause() instanceof BulkIndexException bulkIndexException
            ? bulkIndexException
            : null;
    }

    /**
     * @param written Whether the store wrote the item
     * @param failure Why the store rejected the item, or {@code null}
     * @param conflict Whether the rejection is a version conflict
     */
    private record ItemOutcome(boolean written, @Nullable String failure, boolean conflict) {
    }
}
