package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.transaction.jdbc.oracle.OracleSessionlessTransactionPropagationOperations
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test}

import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class BookingServiceTest(
  bookingService: BookingService,
  seatRepository: SeatRepository,
  transactionPropagationOperations: OracleSessionlessTransactionPropagationOperations
):

  @BeforeEach
  def cleanUp(): Unit = seatRepository.deleteAll()

  @Test
  def testTransactionResumed(): Unit =
    transactionPropagationOperations.withPropagation { () =>
      val seatId = bookingService.holdSeat(Seat("JU501", "2c", "msid"))
      assertTrue(seatRepository.findAll().isEmpty)

      bookingService.ticketSeat(seatId)
      assertTicketedSeat()
    }

  @Test
  def testCurrentTransactionIdExportsSuspendedTransactionId(): Unit =
    // tag::propagation[]
    val (seatId, transactionId) = transactionPropagationOperations.withPropagation { () =>
      val seatId = bookingService.holdSeat(Seat("JU502", "3a", "msid"))
      (seatId, transactionPropagationOperations.currentTransactionId().orElseThrow())
    }

    transactionPropagationOperations.withPropagation(transactionId, () =>
      bookingService.confirmPayment(seatId)
      assertEquals(transactionId, transactionPropagationOperations.currentTransactionId().orElseThrow())
    )
    assertTrue(seatRepository.findAll().isEmpty)

    transactionPropagationOperations.withPropagation(transactionId, () => bookingService.ticketSeat(seatId))
    // end::propagation[]
    assertTicketedSeat()

  @Test
  def testSetTransactionIdImportsIntoActivePropagationState(): Unit =
    val (seatId, transactionId) = transactionPropagationOperations.withPropagation { () =>
      val seatId = bookingService.holdSeat(Seat("JU503", "4b", "msid"))
      (seatId, transactionPropagationOperations.currentTransactionId().orElseThrow())
    }

    transactionPropagationOperations.withPropagation { () =>
      assertTrue(transactionPropagationOperations.currentTransactionId().isEmpty)
      transactionPropagationOperations.setTransactionId(transactionId)
      assertEquals(transactionId, transactionPropagationOperations.currentTransactionId().orElseThrow())

      bookingService.ticketSeat(seatId)
      assertTrue(transactionPropagationOperations.currentTransactionId().isEmpty)
    }
    assertTicketedSeat()

  private def assertTicketedSeat(): Unit =
    assertEquals(List("TICKETED"), seatRepository.findAll().asScala.map(_.status).toList)
