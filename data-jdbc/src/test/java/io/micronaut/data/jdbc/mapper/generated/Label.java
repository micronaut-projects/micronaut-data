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

import io.micronaut.data.annotation.Embeddable;
import org.jspecify.annotations.Nullable;

/**
 * An embedded value whose creator parameters and properties disagree on nullability: the text parameter accepts
 * null and the property never is, the size parameter does not while the property may be. The introspection
 * checks the parameters, so a NULL text is accepted and a NULL size rejected.
 */
@Embeddable
public class Label {

    private final String text;
    @Nullable
    private final Integer size;

    public Label(@Nullable String text, Integer size) {
        this.text = text == null ? "untitled" : text;
        this.size = size;
    }

    public String getText() {
        return text;
    }

    @Nullable
    public Integer getSize() {
        return size;
    }
}
