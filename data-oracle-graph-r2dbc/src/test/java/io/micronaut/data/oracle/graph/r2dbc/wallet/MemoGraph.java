package io.micronaut.data.oracle.graph.r2dbc.wallet;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.oracle.graph.r2dbc.annotation.OracleGraphR2dbcRepository;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import reactor.core.publisher.Flux;

@OracleGraphR2dbcRepository(graph = "memo_graph")
public interface MemoGraph extends ReactorCrudRepository<Memo, Long> {

    /**
     * The name of the column of path steps, in a literal: the rows are still nodes.
     */
    @Query("SELECT * FROM GRAPH_TABLE (memo_graph MATCH (n IS Memo) WHERE n.title <> '\"p__M_\"' COLUMNS (n.id AS \"n__ID_\", n.id AS \"n__id\", 'Memo' AS \"n__LABEL_\", n.title AS \"n__title\", n.body AS \"n__body\", n.attachment AS \"n__attachment\"))")
    Flux<Memo> findAllNotMarked();
}
