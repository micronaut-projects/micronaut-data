package example

import io.micronaut.data.annotation.Query
import io.micronaut.data.graph.annotation.PathLimit
import io.micronaut.data.oracle.graph.annotation.OracleGraphRepository
import io.micronaut.data.repository.CrudRepository

import java.math.BigDecimal

// tag::repository[]
@OracleGraphRepository(graph = "bank_graph") // <1>
trait BankGraph extends CrudRepository[Account, Long]: // <2>

  def findByNameStartsWithOrderByName(prefix: String): List[Account]

  def findByTransfersAmountGreaterThan(amount: BigDecimal): List[Account] // <3>

  @PathLimit(3) // <4>
  def existsPathByTransfers(from: Long, to: Long): Boolean
  // end::repository[]

  // tag::query[]
  @Query("""
    SELECT * FROM GRAPH_TABLE (bank_graph
      MATCH (a IS Account) -[t IS TRANSFERS]-> (b IS Account)
      WHERE t.amount > $amount
      COLUMNS (a.name AS "source", b.name AS "target", t.amount AS "amount"))
    ORDER BY "amount"
    """)
  def largeTransfers(amount: BigDecimal): List[TransferView]
  // end::query[]
