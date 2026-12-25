package example.notification

import io.micronaut.context.ApplicationContext
import io.micronaut.data.jdbc.operations.DefaultJdbcRepositoryOperations
import io.micronaut.data.model.geo.Point
import io.micronaut.data.notification.ChangeOperation
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.{AfterEach, BeforeAll, BeforeEach, Test, TestInstance}

import java.util
import scala.util.Using

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LibraryCacheSpec:

  // The Oracle test container creates its user without this privilege
  @BeforeAll
  def grantChangeNotificationPrivilege(): Unit =
    withContext("datasources.default.username" -> "system", "datasources.default.password" -> "test") { context =>
      execute(context, "GRANT CHANGE NOTIFICATION TO test")
    }

  @BeforeEach
  def prepareData(): Unit =
    withContext("datasources.default.schema-generate" -> "CREATE") { context =>
      context.getBean(classOf[LibraryRepository]).saveAll(util.List.of(
        Library("Library 1", "library1@example.com", 5000, Point(20.46513, 44.80401)),
        Library("Library 2", "library2@example.com", 10000, Point(21.89830, 43.32090))
      ))
    }

  @AfterEach
  def removeData(): Unit =
    withContext()(_.getBean(classOf[LibraryRepository]).deleteAll())

  @Test
  def testObjectChangeNotifications(): Unit =
    withContext("query-notification.object.enabled" -> "true") { context =>
      val repository = context.getBean(classOf[LibraryRepository])
      val cache = context.getBean(classOf[LibraryCache])
      val events = context.getBean(classOf[ChangeEventRecorder])

      val renamed = cache.find("Library 1").get.copy(name = "Renamed", location = Point(20.91140, 44.81250))
      repository.update(renamed)
      assertEquals(Some(ChangeOperation.UPDATE), events.poll().map(_.operation))
      assertEquals(Some(renamed), cache.find("Renamed"))

      val inserted = repository.save(Library("Library 3", "library3@example.com", 8000, Point(21.16560, 44.77220)))
      assertEquals(Some(ChangeOperation.INSERT), events.poll().map(_.operation))
      assertEquals(Some(inserted), cache.find("Library 3"))

      repository.deleteById(inserted.id)
      assertEquals(Some(ChangeOperation.DELETE), events.poll().map(_.operation))
      assertEquals(None, cache.find("Library 3"))

      execute(context, "TRUNCATE TABLE LIBRARY")
      assertEquals(Some(ChangeOperation.INVALIDATE), events.poll().map(_.operation))
      assertEquals(None, cache.find("Renamed"))
    }

  @Test
  def testQueryChangeNotifications(): Unit =
    withContext("query-notification.query.enabled" -> "true") { context =>
      val repository = context.getBean(classOf[LibraryRepository])
      val cache = context.getBean(classOf[LibraryNameCache])
      val events = context.getBean(classOf[ChangeEventRecorder])
      assertFalse(cache.contains("Library 1"))
      assertTrue(cache.contains("Library 2"))

      repository.save(Library("Library 3", "library3@example.com", 12000, Point(20.68960, 44.01650)))
      assertEquals(Some(ChangeOperation.INSERT), events.poll().map(_.operation))
      assertTrue(cache.contains("Library 3"))

      val large = repository.findByCapacityGreaterThanEquals(10000).find(_.name == "Library 2").get
      repository.update(large.copy(capacity = 9000))
      assertEquals(Some(ChangeOperation.UPDATE), events.poll().map(_.operation))
      assertFalse(cache.contains("Library 2"))
    }

  private def withContext(properties: (String, Object)*)(test: ApplicationContext => Unit): Unit =
    val config = util.HashMap[String, Object]()
    config.put("datasources.default.schema-generate", "NONE")
    properties.foreach(config.put(_, _))
    Using.resource(ApplicationContext.run(config, "oracle-cqn"))(test)

  private def execute(context: ApplicationContext, sql: String): Unit =
    context.getBean(classOf[DefaultJdbcRepositoryOperations]).execute { connection =>
      Using.resource(connection.createStatement())(_.execute(sql))
    }
