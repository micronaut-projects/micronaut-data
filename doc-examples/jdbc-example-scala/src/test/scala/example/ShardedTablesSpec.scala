package example

import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.query.builder.sql.{Dialect, SqlQueryBuilder}
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShardedTablesSpec:

  private val builder = SqlQueryBuilder(Dialect.ORACLE)

  private val partitions =
    " PARTITION BY CONSISTENT HASH (\"SUBSCRIBER_ID\") PARTITIONS AUTO TABLESPACE SET TS_SUBSCRIBERS"

  @Test
  def testShardedTableFamily(): Unit =
    val root = builder.buildCreateTableStatements(PersistentEntity.of(classOf[Subscriber]))(0)
    assertTrue(root.startsWith("CREATE SHARDED TABLE \"SUBSCRIBER\" ("), root)
    assertTrue(root.endsWith(")" + partitions), root)

    val child = builder.buildCreateTableStatements(PersistentEntity.of(classOf[Subscription]))(0)
    assertTrue(child.startsWith("CREATE SHARDED TABLE \"SUBSCRIPTION\" ("), child)
    assertTrue(child.contains("PRIMARY KEY(\"SUBSCRIBER_ID\",\"SUBSCRIPTION_NO\")"), child)
    assertTrue(child.endsWith(") PARENT \"SUBSCRIBER\"" + partitions), child)

  @Test
  def testDuplicatedTable(): Unit =
    val sql = builder.buildCreateTableStatements(PersistentEntity.of(classOf[Plan]))(0)
    assertTrue(sql.startsWith("CREATE DUPLICATED TABLE \"PLAN\" ("), sql)
    assertTrue(sql.endsWith(") TABLESPACE PLANS_TSP"), sql)
