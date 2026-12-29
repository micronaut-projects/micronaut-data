package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals}
import org.junit.jupiter.api.{BeforeEach, Test}

import scala.jdk.CollectionConverters.*

@MicronautTest
class UpsertSpec @Inject() (flightRepository: FlightRepository, passengerRepository: PassengerRepository):

  @BeforeEach
  def cleanUp(): Unit =
    flightRepository.deleteAll()
    passengerRepository.deleteAll()

  @Test
  def testUpsert(): Unit =
    val flight = Flight("MN100", "Athens", "London")
    flightRepository.upsert(flight)
    assertFlights(flight)

    val changed = flight.copy(destination = "Paris")
    flightRepository.upsert(changed)
    assertFlights(changed)

  @Test
  def testUpsertAll(): Unit = upsertAll(flightRepository.upsertAll)

  @Test
  def testPutAll(): Unit = upsertAll(flightRepository.put(_))

  @Test
  def testUpsertAllFuture(): Unit = upsertAll(flightRepository.upsertFuture(_).join())

  @Test
  def testPutAndUpsertFuture(): Unit =
    val flight = Flight("MN103", "Athens", "London")
    flightRepository.put(flight)
    assertFlights(flight)

    val changed = flight.copy(destination = "Paris")
    flightRepository.upsertFuture(changed).join()
    assertFlights(changed)

  @Test
  def testUpsertByEmail(): Unit =
    val passenger = passengerRepository.upsertByEmail(Passenger(0, "test@example.com", "testFN", "testLN"))
    assertNotEquals(0L, passenger.id)
    assertPassengers(passenger)

    // A new passenger without an ID, so only the email can match the stored one
    val changed = passengerRepository.upsertByEmailFuture(Passenger(0, "test@example.com", "testFN2", "testLN")).join()
    assertEquals(passenger.copy(firstName = "testFN2"), changed)
    assertPassengers(changed)

  @Test
  def testUpsertAllByEmail(): Unit =
    val passengers = passengerRepository.upsertByEmail(
      List(Passenger(0, "test1@example.com", "testFN1", "testLN1"), Passenger(0, "test2@example.com", "testFN2", "testLN2"))
    )
    assertPassengers(passengers*)

    val changed = passengerRepository.upsertByEmailFuture(passengers.map(_.copy(id = 0, lastName = "changed"))).join()
    assertEquals(passengers.map(_.copy(lastName = "changed")), changed)
    assertPassengers(changed*)

  private def upsertAll(upsert: Iterable[Flight] => Unit): Unit =
    val flights = List(Flight("MN101", "Athens", "London"), Flight("MN102", "Athens", "Paris"))
    upsert(flights)
    assertFlights(flights*)

    val changed = flights.map(_.copy(destination = "Rome"))
    upsert(changed)
    assertFlights(changed*)

  private def assertFlights(flights: Flight*): Unit =
    assertEquals(flights.toSet, flightRepository.findAll().asScala.toSet)

  private def assertPassengers(passengers: Passenger*): Unit =
    assertEquals(passengers.toSet, passengerRepository.findAll().asScala.toSet)
