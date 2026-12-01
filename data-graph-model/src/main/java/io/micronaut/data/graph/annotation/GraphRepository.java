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
 * Marks a repository stereotype as a graph repository. Graph repositories accept explicit queries in the
 * query language of their database, with parameters written as {@code $name}, and support the path and
 * relationship finders of {@code micronaut-data-graph-processor}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
@Documented
public @interface GraphRepository {

    /**
     * @return Whether the stereotype runs on non-blocking operations only, so that the build fails on a method that
     * does not return a reactive or asynchronous type
     */
    boolean nonBlocking() default false;
}
