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
package io.micronaut.data.model.search;

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.exceptions.DataAccessException;
import org.jspecify.annotations.Nullable;

/**
 * Thrown when a search query uses a {@link SearchCapability} the backend does not support, or a construct
 * of the search string grammar, such as an {@code OR} alternative with its own negated terms, that the
 * backend cannot express.
 *
 * @since 5.3.0
 */
@Experimental
public class UnsupportedSearchFeatureException extends DataAccessException {

    private final @Nullable SearchCapability capability;

    /**
     * @param capability The unsupported capability
     * @param backend A description of the backend, for example the SQL dialect name
     */
    public UnsupportedSearchFeatureException(SearchCapability capability, String backend) {
        super("Search feature " + capability + " is not supported by " + backend);
        this.capability = capability;
    }

    /**
     * A search string the backend cannot express, which no {@link SearchCapability} names.
     *
     * @param backend A description of the backend, for example the SQL dialect name
     * @param reason What the backend cannot express
     */
    public UnsupportedSearchFeatureException(String backend, String reason) {
        super(backend + " cannot run this search: " + reason);
        this.capability = null;
    }

    /**
     * @return The unsupported capability, or {@code null} when the search string uses a construct the backend cannot express
     */
    public @Nullable SearchCapability getCapability() {
        return capability;
    }
}
