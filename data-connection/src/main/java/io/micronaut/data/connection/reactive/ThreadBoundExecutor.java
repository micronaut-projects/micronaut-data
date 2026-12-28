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
package io.micronaut.data.connection.reactive;

import io.micronaut.core.annotation.Internal;

import java.util.concurrent.Executor;

/**
 * The executor of a connection that is bound to a single thread. Work that already runs on that thread doesn't need
 * to be scheduled on the executor.
 *
 * @author Denis Stepanov
 * @since 5.3.0
 */
@Internal
public interface ThreadBoundExecutor extends Executor {

    /**
     * @return Whether the current thread is the thread of the connection
     */
    boolean isCurrentThread();
}
