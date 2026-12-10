package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.oracle.graph.annotation.OracleGraphRepository;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;

@OracleGraphRepository(graph = "review_graph")
public interface NavigatorGraph extends CrudRepository<Navigator, Long> {

    List<Navigator> findByPilotsName(String name);
}
