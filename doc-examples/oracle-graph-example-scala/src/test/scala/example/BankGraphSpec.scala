package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.Test

import java.math.BigDecimal
import java.util

@MicronautTest(transactional = false)
class BankGraphSpec(bankGraph: BankGraph):

  @Test
  def testQueries(): Unit =
    // tag::find[]
    val bigSenders = bankGraph.findByTransfersAmountGreaterThan(BigDecimal(1000)) // <1>

    val connected = bankGraph.existsPathByTransfers(1, 3) // <2>
    // end::find[]

    assertEquals(List("Bob"), bigSenders.map(_.name))
    assertTrue(connected)
    assertFalse(bankGraph.existsPathByTransfers(3, 1))
    assertEquals("Alice", bankGraph.findById(1).orElseThrow().name)
    assertEquals(List("Alice", "Bob"), bankGraph.largeTransfers(BigDecimal(100)).map(_.source))

  @Test
  def testSave(): Unit =
    // tag::save[]
    bankGraph.save(Account(5, "Erin", util.List.of())) // <1>

    val erin = bankGraph.findByNameStartsWithOrderByName("Er") // <2>
    // end::save[]

    assertEquals(List("Erin"), erin.map(_.name))
    bankGraph.deleteById(5)
    assertTrue(bankGraph.findById(5).isEmpty)
