package io.micronaut.data.graph.processor

import io.micronaut.data.intercept.annotation.DataMethod
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import spock.lang.Unroll

/**
 * Checks how explicit graph queries are classified as reads or writes.
 */
class GraphRawQueryOperationTypeSpec extends AbstractGraphDataSpec {

    @Unroll
    void "a returning write with return type #returnType is a #operation"() {
        given:
        def repository = buildRepository('test.WriteRepository', """
$MOVIES

@TestGraphRepository
interface WriteRepository extends GenericRepository<Movie, String> {
    @Query(value = "CREATE (m:Movie {title: \$title}) RETURN id(m)", readOnly = false)
    $returnType create(String title);
}
""")

        expect:
        operationType(findMethod(repository, 'create')) == operation

        where:
        returnType                                    | operation
        'List<Long>'                                  | DataMethod.OperationType.QUERY
        'reactor.core.publisher.Flux<Long>'           | DataMethod.OperationType.QUERY
        'reactor.core.publisher.Mono<Long>'           | DataMethod.OperationType.UPDATE
        'long'                                        | DataMethod.OperationType.UPDATE
    }

    void "a SQL comment does not turn a read into a write"() {
        given:
        def repository = buildRepository('test.SqlRepository', """
$MOVIES

@TestOracleRepository
@PropertyGraph("movies")
interface SqlRepository extends GenericRepository<Movie, String> {
    @Query("SELECT COUNT(*) AS result FROM movies -- DELETE stale rows later")
    long countAll();
}
""")

        expect:
        operationType(findMethod(repository, 'countAll')) == DataMethod.OperationType.QUERY
    }

    private static DataMethod.OperationType operationType(ExecutableMethod<?, ?> method) {
        return method.annotationMetadata.enumValue(DataMethod, DataMethod.META_MEMBER_OPERATION_TYPE, DataMethod.OperationType).get()
    }

    private static ExecutableMethod<?, ?> findMethod(BeanDefinition<?> definition, String name) {
        def method = definition.executableMethods.find { it.methodName == name }
        assert method != null: "No method $name"
        return method
    }
}
