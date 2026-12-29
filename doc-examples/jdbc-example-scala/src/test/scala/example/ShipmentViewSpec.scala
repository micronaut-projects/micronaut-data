package example

import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.query.builder.sql.{Dialect, SqlQueryBuilder}
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShipmentViewSpec:

  @Test
  def testDualityViewDefinition(): Unit =
    val sql =
      SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(PersistentEntity.of(classOf[ShipmentView]))(0)

    assertTrue(sql.startsWith("CREATE OR REPLACE JSON RELATIONAL DUALITY VIEW \"EU_SHIPMENT_VIEW\" AS SELECT JSON {"), sql)
    assertTrue(sql.contains("'trackingCode': sh.\"TRACKING_CODE\" WITH NOUPDATE"), sql)
    assertTrue(sql.contains("'cost': GENERATED USING PATH '$.weight * $.rate'"), sql)
    assertTrue(sql.contains("'label': GENERATED USING (UPPER(sh.reference))"), sql)
    assertTrue(sql.contains("'weight': sh.\"WEIGHT\" HIDDEN, 'rate': sh.\"RATE\" HIDDEN}"), sql)
    assertTrue(sql.endsWith("WHERE sh.country IN ('FR', 'DE', 'IT') WITH CHECK OPTION"), sql)
