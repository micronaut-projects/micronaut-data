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
package io.micronaut.data.graph.annotation;

import io.micronaut.core.annotation.Experimental;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code Map<String, List<Object>>} property that holds the relationships of a node whose types the entity
 * does not declare, keyed by relationship type.
 *
 * <p>Saving creates an outgoing relationship of each key's type to each node in its list, saving the nodes first.
 * Reading collects every outgoing relationship whose type no {@link Relationship} property declares, mapping each node
 * to the entity of its label, or to a map of its properties if no entity maps its label. Saving does not remove
 * relationships missing from the map, and leaves those to the nodes read as maps as they are.</p>
 *
 * <p>Supported by Neo4j.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@Documented
public @interface DynamicRelationships {
}
