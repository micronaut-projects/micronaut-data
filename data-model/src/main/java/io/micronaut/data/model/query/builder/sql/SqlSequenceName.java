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
package io.micronaut.data.model.query.builder.sql;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.GeneratedValue;
import org.jspecify.annotations.Nullable;

/**
 * The name of the sequence generating the identity values of a table: either the sequence name derived from the table
 * name, which is always a single identifier (the table name can contain any character, like {@code order.items}), or the
 * explicit reference written by the user in {@link GeneratedValue#ref()}, which is SQL kept as written and can be qualified
 * with a schema.
 *
 * @param name The derived identifier or the explicit reference
 * @param explicitRef Whether the name is the explicit reference of {@link GeneratedValue#ref()}
 * @since 5.3.0
 */
@Internal
public record SqlSequenceName(String name, boolean explicitRef) {

    /**
     * Resolves the sequence name of a table.
     *
     * @param ref The explicit reference of {@link GeneratedValue#ref()}, null or empty if not declared
     * @param tableName The unquoted table name
     * @return The explicit reference if declared, otherwise the identifier derived from the table name
     */
    public static SqlSequenceName of(@Nullable String ref, String tableName) {
        if (StringUtils.isNotEmpty(ref)) {
            return new SqlSequenceName(ref, true);
        }
        return new SqlSequenceName(tableName + SqlQueryBuilderUtils.SEQ_SUFFIX, false);
    }
}
