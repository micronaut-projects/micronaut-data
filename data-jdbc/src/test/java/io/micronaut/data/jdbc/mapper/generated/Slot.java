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
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.model.DataType;

/**
 * A generic embeddable: its persistent entity is shared by every owner, with the type variable bound to the
 * arguments of the owner processed first, so a generated mapper could name the wrong type.
 *
 * @param label The label
 * @param state The state
 * @param <S>   The state type
 */
@Embeddable
public record Slot<S extends Enum<S>>(String label, @TypeDef(type = DataType.STRING) S state) {
}
