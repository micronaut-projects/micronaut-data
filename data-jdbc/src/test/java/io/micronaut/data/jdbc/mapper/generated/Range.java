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
package io.micronaut.data.jdbc.mapper.generated;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Embeddable;

/**
 * An embedded value with a constructor argument and a setter column: nullable, it is null when its constructor
 * argument is, whatever the setter column holds.
 */
@Embeddable
public class Range {

    @Nullable
    private final Integer low;
    @Nullable
    private Integer high;

    public Range(@Nullable Integer low) {
        this.low = low;
    }

    @Nullable
    public Integer getLow() {
        return low;
    }

    @Nullable
    public Integer getHigh() {
        return high;
    }

    public void setHigh(@Nullable Integer high) {
        this.high = high;
    }
}
