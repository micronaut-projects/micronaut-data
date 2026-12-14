package example

import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@MicronautTest(transactional = false, rollback = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SuspendTxTest : AbstractMongoSpec() {

    @Inject
    lateinit var service: SuspendTxService

    private lateinit var executor: ExecutorService

    override fun getProperties(): Map<String, String> {
        return super.getPropertiesForDefaultCustomDB() + getPropertiesForCustomDB()
    }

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

    @Test
    fun `commits`() {
        onCaller {
            service.saveAndSuspend("commit", 10)
            assertTrue(PropagatedContext.getOrEmpty().allElements.isEmpty(), "Leaked ${PropagatedContext.getOrEmpty().allElements}")
        }

        assertEquals(1, service.count("commit"))
        assertEquals(1, service.count("commit-after-suspension"))
    }

    @Test
    fun `rolls back`() {
        assertThrows(IllegalStateException::class.java) { onCaller { service.saveAndFail("rollback") } }

        assertEquals(0, service.count("rollback"))
    }

    @Test
    fun `requires new commits independently`() {
        assertThrows(IllegalStateException::class.java) { onCaller { service.saveThenRequiresNewAndFail("outer") } }

        assertEquals(0, service.count("outer"))
        assertEquals(1, service.count("outer-new"))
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
    }
}
