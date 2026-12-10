package io.micronaut.data.oracle.graph.r2dbc.wallet;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Node;
import org.jspecify.annotations.Nullable;

/**
 * A node with large objects: a CLOB and a BLOB column.
 */
@Node(value = "memos", labels = "Memo")
public record Memo(@Id Long id, String title, @Nullable String body, @io.micronaut.core.annotation.Nullable byte[] attachment) {
}
