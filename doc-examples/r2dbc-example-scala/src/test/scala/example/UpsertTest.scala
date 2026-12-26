package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{BeforeEach, Test}

import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class UpsertTest @Inject() (flightRepository: FlightRepository):

  @BeforeEach
  def cleanUp(): Unit = flightRepository.deleteAll()

  @Test
  def testUpsertMono(): Unit =
    val flight = Flight("MN100", "Athens", "London")
    flightRepository.upsertMono(flight).block()
    assertFlights(flight)

    val changed = flight.copy(destination = "Paris")
    flightRepository.upsertMono(changed).block()
    assertFlights(changed)

  @Test
  def testUpsertFlux(): Unit =
    val flights = List(Flight("MN101", "Athens", "London"), Flight("MN102", "Athens", "Paris"))
    flightRepository.upsertFlux(flights).collectList.block()
    assertFlights(flights*)

    val changed = flights.map(_.copy(destination = "Rome"))
    flightRepository.upsertFlux(changed).collectList.block()
    assertFlights(changed*)

  private def assertFlights(flights: Flight*): Unit =
    assertEquals(flights.toSet, flightRepository.findAll().asScala.toSet)
