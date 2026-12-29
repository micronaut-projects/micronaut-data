package example

import io.micronaut.data.cosmos.config.StorageUpdatePolicy
import io.micronaut.test.support.TestPropertyProvider
import org.testcontainers.containers.CosmosDBEmulatorContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.DockerImageName

import java.nio.file.Files
import java.time.Duration
import java.util
import scala.util.Using

/** Starts one emulator for all the tests, and makes the JVM trust its certificate. */
trait CosmosEmulator extends TestPropertyProvider:

  override def getProperties: util.Map[String, String] = CosmosEmulator.properties

object CosmosEmulator:

  private val image = "mcr.microsoft.com/cosmosdb/linux/azure-cosmos-emulator"

  private lazy val properties: util.Map[String, String] =
    val emulator = CosmosDBEmulatorContainer(DockerImageName.parse(s"$image:vnext-EN20261117pre").asCompatibleSubstituteFor(image))
      .waitingFor(Wait.forLogMessage(".*PostgreSQL=OK, Gateway=OK, Explorer=OK.*", 1).withStartupTimeout(Duration.ofMinutes(3)))
      .withCommand("--protocol", "https")
    emulator.start()

    val keyStore = Files.createTempFile("azure-cosmos-emulator", ".keystore")
    Using.resource(Files.newOutputStream(keyStore)) { out =>
      emulator.buildNewKeyStore().store(out, emulator.getEmulatorKey.toCharArray)
    }
    System.setProperty("javax.net.ssl.trustStore", keyStore.toString)
    System.setProperty("javax.net.ssl.trustStorePassword", emulator.getEmulatorKey)
    System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")

    util.Map.of(
      "azure.cosmos.default-gateway-mode", "true",
      "azure.cosmos.endpoint-discovery-enabled", "false",
      "azure.cosmos.endpoint", emulator.getEmulatorEndpoint,
      "azure.cosmos.key", emulator.getEmulatorKey,
      "azure.cosmos.database.throughput-settings.request-units", "1000",
      "azure.cosmos.database.throughput-settings.auto-scale", "true",
      "azure.cosmos.database.database-name", "testDb",
      "azure.cosmos.database.update-policy", StorageUpdatePolicy.CREATE_IF_NOT_EXISTS.name
    )
