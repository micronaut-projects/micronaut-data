package example

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

/**
 * Regression test for https://github.com/micronaut-projects/micronaut-data/issues/3246: suspend transactions that
 * wait for a pooled connection must not block the threads that the transactions holding connections need to finish.
 */
@MicronautTest(transactional = false)
@Property(name = "datasources.default.max-active", value = "2")
@Property(name = "datasources.default.max-idle", value = "2")
@Property(name = "datasources.default.initial-size", value = "2")
@Property(name = "datasources.default.max-wait", value = "1000")
class SuspendTxPoolExhaustionTest {

    @Inject
    lateinit var service: SuspendTxService

    @Test
    fun `more concurrent suspend transactions than threads and connections complete`() = runBlocking {
        val threads = 2
        val connections = 2
        val calls = 3 * (threads + connections)
        Executors.newFixedThreadPool(threads).asCoroutineDispatcher().use { dispatcher ->
            val results = withTimeout(30.seconds) {
                (1..calls).map { i ->
                    async(dispatcher) { runCatching { service.saveAndSuspend("exhaustion-$i", 50) } }
                }.awaitAll()
            }
            val failures = results.mapNotNull { it.exceptionOrNull() }
            assertTrue(failures.isEmpty(), "Calls failed: $failures")
        }
        assertEquals(calls.toLong(), (1..calls).sumOf { service.count("exhaustion-$it") })
    }
}
