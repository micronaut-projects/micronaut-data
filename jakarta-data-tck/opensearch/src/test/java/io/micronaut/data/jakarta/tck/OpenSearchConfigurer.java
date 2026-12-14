package io.micronaut.data.jakarta.tck;

import io.micronaut.context.ApplicationContextBuilder;
import io.micronaut.context.ApplicationContextConfigurer;
import org.opensearch.testcontainers.OpenSearchContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;

/**
 * Starts one OpenSearch container for the run and points every TCK deployment at it.
 */
public final class OpenSearchConfigurer implements ApplicationContextConfigurer {

    // the disk watermarks would block index creation on a nearly full Docker disk, which the TCK does not fill
    private static final OpenSearchContainer<?> OPENSEARCH = new OpenSearchContainer<>(DockerImageName.parse("opensearchproject/opensearch:3.2.0"))
        .withEnv("cluster.routing.allocation.disk.threshold_enabled", "false");

    @Override
    public void configure(ApplicationContextBuilder builder) {
        OPENSEARCH.start();
        builder.properties(Map.of(
            "micronaut.opensearch.httpclient5.http-hosts", OPENSEARCH.getHttpHostAddress(),
            // each deployment starts from empty indexes
            "micronaut.data.search.schema-generate", "CREATE_DROP",
            // refresh the shard on every write: the default WAIT_FOR blocks each write until the next periodic
            // refresh (1 second), and the TCK inserts its test data one entity at a time
            "micronaut.data.search.refresh", "TRUE",
            // Jakarta Data expects NonUniqueResultException from a single-result query that matches several entities
            "micronaut.data.search.unique-result-on-find-one", "true"
        ));
    }
}
