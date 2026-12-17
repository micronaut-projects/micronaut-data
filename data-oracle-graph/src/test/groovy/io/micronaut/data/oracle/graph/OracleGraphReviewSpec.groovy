package io.micronaut.data.oracle.graph

import io.micronaut.context.annotation.Property
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.model.Sort
import io.micronaut.data.oracle.graph.operations.OracleGraphRepositoryOperations
import io.micronaut.data.oracle.graph.review.Gauge
import io.micronaut.data.oracle.graph.review.GaugeGraph
import io.micronaut.data.oracle.graph.review.Navigator
import io.micronaut.data.oracle.graph.review.NavigatorGraph
import io.micronaut.data.oracle.graph.review.Pilot
import io.micronaut.data.oracle.graph.review.PilotGraph
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.transaction.TransactionOperations
import jakarta.inject.Inject
import spock.lang.Specification

import javax.sql.DataSource
import java.sql.Connection
import java.sql.ResultSet
import java.time.LocalDate

/**
 * Reads and writes properties of the types and names that Oracle maps in ways of its own: versions, booleans stored
 * as NUMBER(1), decimals, dates, large objects, and edge tables whose generated columns would share a name.
 */
@MicronautTest(transactional = false)
@Property(name = "datasources.default.schema-generate", value = "CREATE_DROP")
@Property(name = "datasources.default.packages", value = "io.micronaut.data.oracle.graph.review")
class OracleGraphReviewSpec extends Specification {

    @Inject
    GaugeGraph gaugeGraph

    @Inject
    PilotGraph pilotGraph

    @Inject
    NavigatorGraph navigatorGraph

    @Inject
    TransactionOperations<Connection> transactionOperations

    @Inject
    DataSource dataSource

    @Inject
    OracleGraphRepositoryOperations operations

    void setup() {
        sql("DELETE FROM " + fliesWith(), "DELETE FROM calibrations", "DELETE FROM targets_aims_at",
            "DELETE FROM pilots", "DELETE FROM navigators", "DELETE FROM targets", "DELETE FROM gauges")
    }

    void "a read returns the version, which the next update checks"() {
        when:
        gaugeGraph.save(new Gauge(1L, "Boiler"))
        def first = gaugeGraph.findById(1L).get()
        def stale = gaugeGraph.findById(1L).get()

        then:
        first.version == 0L

        when:
        first.name = "Boiler 1"
        gaugeGraph.update(first)

        then:
        gaugeGraph.findById(1L).get().version == 1L

        when:
        stale.name = "Stale"
        gaugeGraph.update(stale)

        then:
        thrown(OptimisticLockException)
        gaugeGraph.findById(1L).get().name == "Boiler 1"
    }

    void "a boolean stored as NUMBER(1) is tested for true and false"() {
        given:
        def on = new Gauge(1L, "On")
        on.active = true
        gaugeGraph.saveAll([on, new Gauge(2L, "Off")])

        expect:
        gaugeGraph.findByActiveTrue()*.name == ["On"]
        gaugeGraph.findByActiveFalse()*.name == ["Off"]
        gaugeGraph.findById(1L).get().active
    }

    void "a decimal is bound as a number, whatever the decimal separator of the session"() {
        given:
        def high = new Gauge(1L, "High")
        high.reading = new BigDecimal("2.5")
        def low = new Gauge(2L, "Low")
        low.reading = new BigDecimal("1.25")
        gaugeGraph.saveAll([high, low])

        expect:
        transactionOperations.executeWrite { status ->
            def connection = status.connection
            connection.createStatement().withCloseable { it.execute("ALTER SESSION SET NLS_NUMERIC_CHARACTERS = ',.'") }
            try {
                gaugeGraph.findByReadingGreaterThan(new BigDecimal("1.5"))*.name
            } finally {
                connection.createStatement().withCloseable { it.execute("ALTER SESSION SET NLS_NUMERIC_CHARACTERS = '.,'") }
            }
        } == ["High"]
        gaugeGraph.findById(2L).get().reading == new BigDecimal("1.25")
    }

    void "large objects are read before the statement is closed"() {
        given:
        def gauge = new Gauge(1L, "Logger")
        gauge.notes = "x" * 5000
        gauge.data = [1, 2, 3] as byte[]
        gaugeGraph.save(gauge)

        when:
        def found = gaugeGraph.findById(1L).get()

        then:
        found.notes == "x" * 5000
        found.data == [1, 2, 3] as byte[]
    }

    void "starts with, contains and ends with match the wildcards of LIKE as characters"() {
        given:
        gaugeGraph.saveAll([new Gauge(1L, "a_b"), new Gauge(2L, "axb"), new Gauge(3L, "50%"), new Gauge(4L, "500"), new Gauge(5L, "c\\d")])

        expect:
        gaugeGraph.findByNameStartsWith("a_")*.name == ["a_b"]
        gaugeGraph.findByNameContains("%")*.name == ["50%"]
        gaugeGraph.findByNameEndsWith("_b")*.name == ["a_b"]
        gaugeGraph.findByNameContains("\\")*.name == ["c\\d"]
    }

    void "an empty collection is in nothing, and NOT IN of it is everything"() {
        given:
        gaugeGraph.saveAll([new Gauge(1L, "One"), new Gauge(2L, "Two")])

        expect:
        gaugeGraph.findByIdIn([]) == []
        gaugeGraph.findByIdNotIn([1L])*.name == ["Two"]
        operations.executeQuery('SELECT * FROM GRAPH_TABLE (review_graph MATCH (n IS Gauge) WHERE NOT (n.id IN ($ids)) COLUMNS (n.id AS "id"))', [ids: []]).size() == 2
        operations.executeQuery('SELECT * FROM GRAPH_TABLE (review_graph MATCH (n IS Gauge) WHERE n.id IN ($ids) COLUMNS (n.id AS "id"))', [ids: []]).size() == 0
        gaugeGraph.findAll(where { root, cb -> root.get("id").in([]) }) == []
        gaugeGraph.findAll(where { root, cb -> cb.not(root.get("id").in([])) })*.name.sort() == ["One", "Two"]
    }

    void "a collection of more values than Oracle lists is rejected"() {
        when:
        gaugeGraph.findByIdIn((1L..1001L).toList())

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("ORA-01795")
    }

    void "a date literal is compared as a date"() {
        given:
        def old = new Gauge(1L, "Old")
        old.installed = LocalDate.of(2020, 5, 1)
        def recent = new Gauge(2L, "Recent")
        recent.installed = LocalDate.of(2024, 5, 1)
        gaugeGraph.saveAll([old, recent])

        expect:
        gaugeGraph.findAll(where { root, cb -> cb.greaterThan(root.get("installed"), cb.literal(LocalDate.of(2022, 1, 1))) })*.name == ["Recent"]
    }

    void "a sort puts nulls first or last, and orders a projection by the property it selects"() {
        given:
        def dated = new Gauge(1L, "Dated")
        dated.installed = LocalDate.of(2020, 5, 1)
        gaugeGraph.saveAll([dated, new Gauge(2L, "Undated")])

        expect:
        gaugeGraph.findByIdGreaterThan(0L, Sort.of(new Sort.Order("installed", Sort.Order.Direction.ASC, false, Sort.Order.NullOrdering.FIRST)))*.name == ["Undated", "Dated"]
        gaugeGraph.findByIdGreaterThan(0L, Sort.of(new Sort.Order("installed", Sort.Order.Direction.DESC, false, Sort.Order.NullOrdering.LAST)))*.name == ["Dated", "Undated"]
        gaugeGraph.findNameByIdGreaterThan(0L, Sort.of(Sort.Order.desc("name"))) == ["Undated", "Dated"]
    }

    void "the two sides of an undirected relationship share one edge table"() {
        given:
        pilotGraph.save(new Pilot(1L, "Amelia", []))
        navigatorGraph.save(new Navigator(2L, "Fred", []))
        // Either side may own the table, which holds the edge in its own direction
        sql(fliesWith() == "PILOTS_FLIES_WITH"
            ? "INSERT INTO pilots_flies_with (pilotId, navigatorsId) VALUES (1, 2)"
            : "INSERT INTO navigators_flies_with (navigatorId, pilotsId) VALUES (2, 1)")

        expect:
        query("SELECT table_name FROM user_tables WHERE table_name LIKE '%FLIES_WITH%'").size() == 1
        pilotGraph.findByNavigatorsName("Fred")*.name() == ["Amelia"]
        navigatorGraph.findByPilotsName("Amelia")*.name() == ["Fred"]
    }

    void "the columns of an edge table that would share a name are told apart"() {
        expect: "a relationship named after its owner, and a relationship entity with the names of the owner column"
        query("SELECT column_name FROM user_tab_columns WHERE table_name = 'TARGETS_AIMS_AT' ORDER BY column_name") == ["DESTINATIONID", "TARGETID"]
        query("SELECT column_name FROM user_tab_columns WHERE table_name = 'CALIBRATIONS' ORDER BY column_name") == ["GAUGEID", "ID", "OWNERID", "SOURCEID", "TARGETID"]
    }

    void "a repository of the data source named with an empty name builds its graph"() {
        expect:
        query("SELECT DISTINCT graph_name FROM user_pg_elements WHERE graph_name = 'TARGET_GRAPH'") == ["TARGET_GRAPH"]
    }

    private String fliesWith() {
        query("SELECT table_name FROM user_tables WHERE table_name LIKE '%FLIES_WITH%'")[0]
    }

    private static PredicateSpecification<Gauge> where(Closure<?> predicate) {
        return predicate as PredicateSpecification<Gauge>
    }

    private void sql(String... statements) {
        DelegatingDataSource.unwrapDataSource(dataSource).connection.withCloseable { connection ->
            connection.createStatement().withCloseable { statement ->
                statements.each { statement.execute(it) }
            }
        }
    }

    private List<String> query(String query) {
        DelegatingDataSource.unwrapDataSource(dataSource).connection.withCloseable { connection ->
            connection.createStatement().withCloseable { statement ->
                ResultSet rs = statement.executeQuery(query)
                rs.withCloseable {
                    List<String> values = []
                    while (rs.next()) {
                        values << rs.getString(1)
                    }
                    values
                }
            }
        }
    }
}
