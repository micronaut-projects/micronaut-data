package example

import io.micronaut.context.annotation.Property
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource
import kotlin.time.Duration.Companion.seconds

/**
 * Suspend transactions with Hibernate, including the regression test for
 * https://github.com/micronaut-projects/micronaut-data/issues/3246.
 */
@MicronautTest(transactional = false)
@Property(name = "datasources.default.max-active", value = "2")
@Property(name = "datasources.default.max-idle", value = "2")
@Property(name = "datasources.default.initial-size", value = "2")
@Property(name = "datasources.default.max-wait", value = "1000")
class SuspendTxTest {

    @Inject
    lateinit var service: SuspendTxService

    @Inject
    lateinit var dataSource: DataSource

    private lateinit var executor: ExecutorService

    @BeforeEach
    fun setup() {
        service.deleteAll()
        executor = Executors.newFixedThreadPool(2) { Thread(it, "caller") }
    }

    @AfterEach
    fun cleanup() {
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    private fun <T> onCaller(block: suspend CoroutineScope.() -> T): T = runBlocking(executor.asCoroutineDispatcher(), block)

    private fun assertNoConnectionLeaked() {
        val raw = DelegatingDataSource.unwrapDataSource(dataSource)
        val connections = (1..2).map { raw.connection }
        connections.forEach { it.close() }
    }

    @Test
    fun `more concurrent suspend transactions than threads and connections complete`() {
        val calls = 3 * (2 + 2)
        val results = onCaller {
            withTimeout(30.seconds) {
                (1..calls).map { i -> async { runCatching { service.saveAndSuspend("exhaustion-$i", 50) } } }.awaitAll()
            }
        }
        val failures = results.mapNotNull { it.exceptionOrNull() }
        assertTrue(failures.isEmpty(), "Calls failed: $failures")
        assertEquals(calls, (1..calls).sumOf { service.count("exhaustion-$it") })
        assertNoConnectionLeaked()
    }

    @Test
    fun `commits`() {
        onCaller { service.saveAndSuspend("commit", 10) }

        assertEquals(1, service.count("commit"))
        assertEquals(1, service.count("commit-after-suspension"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `rolls back`() {
        assertThrows(IllegalStateException::class.java) { onCaller { service.saveAndFail("rollback") } }

        assertEquals(0, service.count("rollback"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `requires new commits independently`() {
        assertThrows(IllegalStateException::class.java) { onCaller { service.saveThenRequiresNewAndFail("outer") } }

        assertEquals(0, service.count("outer"))
        assertEquals(1, service.count("outer-new"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `cancellation while waiting for a connection returns promptly and does not leak the connection`() {
        val raw = DelegatingDataSource.unwrapDataSource(dataSource)
        val held = (1..2).map { raw.connection }
        try {
            onCaller {
                val waiting = launch(start = CoroutineStart.UNDISPATCHED) { service.saveAndSuspend("cancelled-waiting", 10) }
                delay(200)
                assertTrue(waiting.isActive)
                waiting.cancel()
                withTimeout(1.seconds) { waiting.join() }
            }
        } finally {
            held.forEach { it.close() }
        }
        Thread.sleep(500)
        assertEquals(0, service.count("cancelled-waiting"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `cancellation inside the method rolls back`() {
        onCaller {
            val saved = CompletableDeferred<Unit>()
            val running = launch { service.saveAndAwaitCancellation("cancelled-running", saved) }
            withTimeout(5.seconds) { saved.await() }
            running.cancel()
            withTimeout(5.seconds) { running.join() }
        }

        assertEquals(0, service.count("cancelled-running"))
        assertNoConnectionLeaked()
    }
}
