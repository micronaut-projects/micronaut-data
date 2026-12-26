package example

import io.micronaut.test.support.TestPropertyProvider
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.DockerImageName

import java.time.Duration
import java.util

trait ElasticsearchTestPropertyProvider extends TestPropertyProvider:

  override def getProperties: util.Map[String, String] =
    val elasticsearch = ElasticsearchTestPropertyProvider.elasticsearch
    elasticsearch.start()
    util.Map.of("elasticsearch.http-hosts", s"http://${elasticsearch.getHost}:${elasticsearch.getMappedPort(9200)}")

object ElasticsearchTestPropertyProvider:

  private class ElasticsearchServer extends GenericContainer[ElasticsearchServer](
    DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:9.1.0"))

  private val elasticsearch = ElasticsearchServer()
    .withExposedPorts(9200)
    .withEnv("xpack.security.enabled", "false")
    .withEnv("discovery.type", "single-node")
    // a nearly full disk must not make the shards unassignable
    .withEnv("cluster.routing.allocation.disk.threshold_enabled", "false")
    .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
    .waitingFor(Wait.forHttp("/").forPort(9200).forStatusCode(200).withStartupTimeout(Duration.ofMinutes(3)))
