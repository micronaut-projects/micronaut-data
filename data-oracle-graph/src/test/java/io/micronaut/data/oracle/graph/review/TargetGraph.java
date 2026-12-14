package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.oracle.graph.annotation.OracleGraphRepository;
import io.micronaut.data.repository.GenericRepository;

/**
 * Names the default data source with an empty name, which schema generation reads as the default data source.
 */
@OracleGraphRepository(value = "", graph = "target_graph")
public interface TargetGraph extends GenericRepository<Target, Long> {
}
