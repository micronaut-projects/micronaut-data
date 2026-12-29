package example

import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.query.builder.sql.{Dialect, SqlQueryBuilder}
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.Test

class CountryRegionSpec:

  private val builder = SqlQueryBuilder(Dialect.H2)

  @Test
  def testRawNamingStrategy(): Unit =
    assertEquals("CountryRegion", PersistentEntity.of(classOf[CountryRegion]).getPersistedName)

  @Test
  def testEmbeddedId(): Unit =
    val sql = builder.buildCreateTableStatements(PersistentEntity.of(classOf[Project]))(0)
    assertTrue(sql.contains("PRIMARY KEY(`department_id`,`project_id`)"), sql)
