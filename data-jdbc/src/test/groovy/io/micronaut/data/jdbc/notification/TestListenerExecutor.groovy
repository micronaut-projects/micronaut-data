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
package io.micronaut.data.jdbc.notification

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * One daemon pool shared by the notification specs to run listener queues, so tests do not leave
 * a pool of non-daemon threads behind for every queue they create.
 */
final class TestListenerExecutor {
    static final ExecutorService INSTANCE = Executors.newCachedThreadPool { Runnable task ->
        def thread = new Thread(task, 'test-change-listener')
        thread.daemon = true
        thread
    }

    private TestListenerExecutor() {
    }
}
