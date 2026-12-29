package example

import io.micronaut.transaction.annotation.OracleTransactional
import jakarta.inject.Singleton

@Singleton
class BookingService(seatRepository: SeatRepository):

  @OracleTransactional(sessionless = OracleTransactional.Sessionless.SUSPEND, timeout = 60)
  def holdSeat(seat: Seat): Long = seatRepository.save(seat).id

  @OracleTransactional(sessionless = OracleTransactional.Sessionless.RESUME_AND_SUSPEND)
  def confirmPayment(id: Long): Unit = setStatus(id, "PAID")

  @OracleTransactional(sessionless = OracleTransactional.Sessionless.REQUIRES_SUSPENDED)
  def ticketSeat(id: Long): Unit = setStatus(id, "TICKETED")

  private def setStatus(id: Long, status: String): Unit =
    val seat = seatRepository.findById(id).orElseThrow(() => RuntimeException("Seat not found"))
    seatRepository.update(seat.copy(status = status))
