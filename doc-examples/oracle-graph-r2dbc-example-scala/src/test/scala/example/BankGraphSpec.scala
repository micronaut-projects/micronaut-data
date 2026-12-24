package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

import java.math.BigDecimal
import java.util

@MicronautTest(transactional = false)
class BankGraphSpec(bankGraph: BankGraph):

  @AfterEach
  def cleanup(): Unit = bankGraph.deleteById(5).block()

  @Test
  def testReactive(): Unit =
    // tag::reactive[]
    val bigSenders = bankGraph.save(Account(5, "Erin", util.List.of())) // <1>
      .thenMany(bankGraph.findByTransfersAmountGreaterThan(BigDecimal(1000))) // <2>
      .map(_.name)
      .collectList()
      .block() // <3>
    // end::reactive[]

    assertEquals(util.List.of("Bob"), bigSenders)
    assertEquals("Erin", bankGraph.findById(5).block().name)
    assertTrue(bankGraph.existsPathByTransfers(1, 3).block())
