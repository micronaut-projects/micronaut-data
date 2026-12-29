package example

import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.query.builder.sql.{Dialect, SqlQueryBuilder}
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.Test

class JsonViewEntitiesTest:

  @Test
  def testEntitiesHaveTheColumnsOfTheViews(): Unit =
    assertColumn("name", classOf[Student], "name")
    assertColumn("student_id", classOf[StudentClass], "studentId")
    assertColumn("name", classOf[Teacher], "name")

  @Test
  def testTheViewHasItsFieldsAndItsJoin(): Unit =
    val sql = SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(PersistentEntity.of(classOf[StudentView])).mkString("\n")
    assertTrue(sql.contains("'name': s.\"NAME\""), sql)
    assertTrue(sql.contains("WHERE s.\"ID\"=sc.\"STUDENT_ID\""), sql)

  private def assertColumn(column: String, entity: Class[?], property: String): Unit =
    assertEquals(column, PersistentEntity.of(entity).getPropertyByName(property).getPersistedName)
