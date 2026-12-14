package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.model.Sort;
import io.micronaut.data.oracle.graph.annotation.OracleGraphRepository;
import io.micronaut.data.repository.CrudRepository;
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification;

import java.math.BigDecimal;
import java.util.List;

@OracleGraphRepository(graph = "review_graph")
public interface GaugeGraph extends CrudRepository<Gauge, Long> {

    List<Gauge> findByActiveTrue();

    List<Gauge> findByActiveFalse();

    List<Gauge> findByReadingGreaterThan(BigDecimal reading);

    List<Gauge> findByNameStartsWith(String prefix);

    List<Gauge> findByNameContains(String part);

    List<Gauge> findByNameEndsWith(String suffix);

    List<Gauge> findByIdIn(List<Long> ids);

    List<Gauge> findByIdNotIn(List<Long> ids);

    List<Gauge> findByIdGreaterThan(Long id, Sort sort);

    List<String> findNameByIdGreaterThan(Long id, Sort sort);

    List<Gauge> findAll(PredicateSpecification<Gauge> specification);
}
