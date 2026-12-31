package example

import io.micronaut.context.annotation.Property
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.sql.DataSource
import kotlin.time.Duration.Companion.seconds

@MicronautTest(transactional = false)
@Property(name = "micronaut.executors.blocking.type", value = "fixed")
@Property(name = "micronaut.executors.blocking.number-of-threads", value = "1")
@Property(name = "datasources.default.max-active", value = "1")
@Property(name = "datasources.default.max-idle", value = "1")
@Property(name = "datasources.default.initial-size", value = "1")
@Property(name = "datasources.default.max-wait", value = "2000")
class SuspendTxCancelledBeginTest {

    @Inject
    lateinit var service: SuspendTxService

    @Inject
    lateinit var dataSource: DataSource

    @Test
    fun `a begin cancelled while waiting releases its connection to the next waiter`() {
        service.deleteAll()
        val held = DelegatingDataSource.unwrapDataSource(dataSource).connection
        runBlocking {
            // Both begins queue on the single blocking worker, the cancelled one first
            val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { service.saveAndSuspend("cancelled-begin", 10) }
            val next = async(start = CoroutineStart.UNDISPATCHED) { service.saveAndSuspend("next-begin", 10) }
            delay(200)
            cancelled.cancel()
            held.close()

            withTimeout(5.seconds) { next.await() }
            assertTrue(cancelled.isCancelled)
        }
        assertEquals(0, service.count("cancelled-begin"))
        assertEquals(1, service.count("next-begin"))
    }
}
