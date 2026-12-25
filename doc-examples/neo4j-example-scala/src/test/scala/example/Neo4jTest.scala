package example

import io.micronaut.test.support.TestPropertyProvider
import org.junit.jupiter.api.TestInstance
import org.neo4j.harness.Neo4jBuilders

import java.util

/** Connects the application of a test to a Neo4j server that runs in the test process. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
trait Neo4jTest extends TestPropertyProvider:

  override def getProperties: util.Map[String, String] = util.Map.of("neo4j.uri", EmbeddedNeo4j.boltUri)

object EmbeddedNeo4j:

  lazy val boltUri: String = start()

  /** A second server, for the driver of the archive. */
  lazy val archiveBoltUri: String = start()

  private def start(): String =
    val server = Neo4jBuilders.newInProcessBuilder().withDisabledServer().build()
    sys.addShutdownHook(server.close())
    server.boltURI().toString
