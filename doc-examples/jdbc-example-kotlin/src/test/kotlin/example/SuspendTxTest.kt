package example

import io.micronaut.context.annotation.Property
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.support.TransactionExecutionListener
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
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
import java.sql.Connection
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource
import kotlin.time.Duration.Companion.seconds

@Singleton
class BeginThreadRecorder : TransactionExecutionListener<Connection> {
    val threads = ConcurrentLinkedQueue<String>()

    override fun beforeBegin(connectionStatus: ConnectionStatus<Connection>, definition: TransactionDefinition) {
        threads.add(Thread.currentThread().name)
    }
}

@MicronautTest(transactional = false)
@Property(name = "datasources.default.max-active", value = "2")
@Property(name = "datasources.default.max-idle", value = "2")
@Property(name = "datasources.default.initial-size", value = "2")
@Property(name = "datasources.default.max-wait", value = "2000")
class SuspendTxTest {

    @Inject
    lateinit var service: SuspendTxService

    @Inject
    lateinit var dataSource: DataSource

    @Inject
    lateinit var beginThreads: BeginThreadRecorder

    private lateinit var executor: ExecutorService

    @BeforeEach
    fun setup() {
        service.deleteAll()
        beginThreads.threads.clear()
        executor = Executors.newFixedThreadPool(2) { Thread(it, "caller") }
    }

    @AfterEach
    fun cleanup() {
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    private fun <T> onCaller(block: suspend CoroutineScope.() -> T): T = runBlocking(executor.asCoroutineDispatcher(), block)

    private fun assertNoConnectionLeaked() {
        // Every connection of the pool can be borrowed at once
        val raw = DelegatingDataSource.unwrapDataSource(dataSource)
        val connections = (1..2).map { raw.connection }
        connections.forEach { it.close() }
    }

    @Test
    fun `commits and begins off the caller's threads`() {
        onCaller {
            service.saveAndSuspend("commit", 10)
            assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty(), "Leaked ${PropagatedContext.getOrEmpty().allElements}")
        }

        assertEquals(1, service.count("commit"))
        assertEquals(1, service.count("commit-after-suspension"))
        assertTrue(beginThreads.threads.isNotEmpty())
        assertTrue(beginThreads.threads.none { it.startsWith("caller") }, "Began on ${beginThreads.threads}")
        assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty())
        assertNoConnectionLeaked()
    }

    @Test
    fun `does not leak the transaction into the caller when a suspend repository call completes the method`() {
        onCaller {
            service.saveWithSuspendRepository("suspend-repository")
            assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty(), "Leaked ${PropagatedContext.getOrEmpty().allElements}")
        }

        assertEquals(1, service.count("suspend-repository"))
        assertEquals(1, service.count("suspend-repository-suspend-repository"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `does not leak the transaction into the caller when a joined suspend repository call completes the method`() {
        onCaller { service.saveAndSuspend("joined-repository", 10) }

        runBlocking {
            assertEquals("joined-repository", service.findInJoinedRepositoryTransaction("joined-repository")?.name)
            assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty(), "Leaked ${PropagatedContext.getOrEmpty().allElements}")
        }
        assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty(), "Leaked ${PropagatedContext.getOrEmpty().allElements}")
        assertNoConnectionLeaked()
    }

    @Test
    fun `rolls back`() {
        val e = assertThrows(IllegalStateException::class.java) {
            onCaller {
                try {
                    service.saveAndFail("rollback")
                } finally {
                    assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty(), "Leaked ${PropagatedContext.getOrEmpty().allElements}")
                }
            }
        }

        assertEquals("failed", e.message)
        assertEquals(0, service.count("rollback"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `commits a failure excluded by the rollback rules`() {
        val e = assertThrows(IllegalArgumentException::class.java) { onCaller { service.saveAndFailWithoutRollback("no-rollback") } }

        assertEquals("failed without rollback", e.message)
        assertEquals(1, service.count("no-rollback"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `joins the transaction propagated in the coroutine`() {
        onCaller { service.saveThenJoin("join", false) }
        assertEquals(1, service.count("join"))
        assertEquals(1, service.count("join-joined"))
        // The outer transaction begins off the caller's threads, the joined one does not borrow and begins in place
        assertEquals(listOf(false), beginThreads.threads.map { it.startsWith("caller") })

        assertThrows(IllegalStateException::class.java) { onCaller { service.saveThenJoin("join-failed", true) } }
        assertEquals(0, service.count("join-failed"))
        assertEquals(0, service.count("join-failed-joined"))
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
    fun `read only`() {
        assertTrue(onCaller { service.isReadOnly() })
        assertNoConnectionLeaked()
    }

    @Test
    fun `completes on the caller's threads when the method ends with a tail call`() {
        val releaseThread = AtomicReference<String>()

        onCaller { service.saveAndEndWithDelay("tail", releaseThread) }

        assertEquals(1, service.count("tail"))
        assertTrue(releaseThread.get().startsWith("caller"), releaseThread.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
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
        // The connection borrowed after the cancellation is rolled back and released on the blocking executor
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

    @Test
    fun `statements on another dispatcher stay in the transaction`() {
        onCaller { service.saveOnOtherDispatcher("other", Dispatchers.IO, false) }
        assertEquals(1, service.count("other"))
        assertEquals(1, service.count("other-other-dispatcher"))

        assertThrows(IllegalStateException::class.java) { onCaller { service.saveOnOtherDispatcher("other-failed", Dispatchers.IO, true) } }
        assertEquals(0, service.count("other-failed"))
        assertEquals(0, service.count("other-failed-other-dispatcher"))
        assertNoConnectionLeaked()
    }

    @Test
    fun `body runs on the caller's dispatcher before and after a suspension`() {
        val threads = CopyOnWriteArrayList<String>()

        onCaller { service.saveAndRecordThreads("dispatcher", threads) }

        assertEquals(2, threads.size)
        assertTrue(threads.all { it.startsWith("caller") }, "Ran on $threads")
        assertEquals(1, service.count("dispatcher"))
    }
}
