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
package io.micronaut.data.search.elasticsearch.convert;

import io.micronaut.serde.annotation.Serdeable;

/**
 * An amount of money that an attribute converter stores as a string of cents. It is serdeable, so a
 * document written without the converter holds it as an object.
 *
 * @param cents The cents
 */
@Serdeable
public record Amount(long cents) {
}
