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
package io.micronaut.data.runtime.convert;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.vector.Vector;

import java.util.Set;

/**
 * Checks of the vector types a vector type converter supports, shared by the JDBC and R2DBC converters: an exact-type
 * lookup first, then a plain loop, without streams or lambdas.
 *
 * @since 5.3.0
 */
@Internal
public final class VectorTypeSupport {

    private VectorTypeSupport() {
    }

    /**
     * Whether a value of the given vector class can be written: one of the supported types is the class or a supertype.
     *
     * @param supportedTypes the supported vector types
     * @param vectorType the runtime class of the vector
     * @return {@code true} if supported
     */
    public static boolean supportsValueType(Set<Class<? extends Vector>> supportedTypes, Class<?> vectorType) {
        if (supportedTypes.contains(vectorType)) {
            return true;
        }
        for (Class<? extends Vector> supportedType : supportedTypes) {
            if (supportedType.isAssignableFrom(vectorType)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a vector can be read as the given target type: the target is one of the supported types or a supertype.
     *
     * @param supportedTypes the supported vector types
     * @param targetType the requested vector type
     * @return {@code true} if supported
     */
    public static boolean supportsTargetType(Set<Class<? extends Vector>> supportedTypes, Class<?> targetType) {
        if (supportedTypes.contains(targetType)) {
            return true;
        }
        for (Class<? extends Vector> supportedType : supportedTypes) {
            if (targetType.isAssignableFrom(supportedType)) {
                return true;
            }
        }
        return false;
    }
}
