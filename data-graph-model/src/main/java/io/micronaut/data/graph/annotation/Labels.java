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
 * Marks a collection of strings that holds the labels of a node beyond those its entity declares.
 *
 * <p>Saving adds each label to the node, and reading collects every label the entity does not declare. Saving only
 * adds: a label taken out of the collection stays on the node and comes back on the next read. Remove it with an
 * explicit query.</p>
 *
 * <p>Supported by Neo4j. Apache AGE nodes have a single label, so an entity with this property fails the build.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@Documented
public @interface Labels {
}
