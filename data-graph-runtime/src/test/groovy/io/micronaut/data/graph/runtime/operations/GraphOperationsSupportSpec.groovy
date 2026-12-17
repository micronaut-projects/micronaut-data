package io.micronaut.data.graph.runtime.operations

import io.micronaut.context.ApplicationContext
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.convert.ConversionService
import io.micronaut.data.graph.runtime.GraphEntityMapper
import io.micronaut.data.graph.runtime.entities.Animal
import io.micronaut.data.graph.runtime.entities.Dog
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.function.Function

/**
 * Checks parts of the graph operations that need no database.
 */
class GraphOperationsSupportSpec extends Specification {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run()

    @Shared
    GraphEntityMapper mapper = new GraphEntityMapper(context.getBean(RuntimeEntityRegistry), ConversionService.SHARED, Function.identity(), null)

    void "the saved targets of dynamic relationships keep the types the property declares"() {
        given:
        def property = BeanIntrospection.getIntrospection(Animal).getRequiredProperty('related', Object)
        def rex = new Dog(name: 'Rex')
        def saved = new Dog(name: 'Rex')
        Map<Object, Object> original = [FRIEND: [rex] as Set]

        when:
        def value = AbstractGraphRepositoryOperations.dynamicRelationshipsValue(mapper, mapper.getEntity(Animal), property, original, [FRIEND: [saved]])

        then: 'the targets are a set, as declared, holding the saved instances'
        value.keySet() == ['FRIEND'] as Set
        value.FRIEND instanceof Set
        value.FRIEND.first().is(saved)
    }

    void "the limits must be greater than zero"() {
        given:
        def configuration = new GraphOperationsConfiguration()

        when:
        configuration.maxPathDepth = 0

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'micronaut.data.graph.max-path-depth must be greater than zero, but was 0'

        when:
        configuration.queryCacheSize = -1

        then:
        e = thrown(IllegalArgumentException)
        e.message == 'micronaut.data.graph.query-cache-size must be greater than zero, but was -1'

        when:
        configuration.maxPathDepth = 3
        configuration.queryCacheSize = 16

        then:
        configuration.maxPathDepth == 3
        configuration.queryCacheSize == 16
    }

    void "the limits are rejected when the configuration is bound"() {
        when:
        ApplicationContext.run(['micronaut.data.graph.max-path-depth': 0]).withCloseable {
            it.getBean(GraphOperationsConfiguration)
        }

        then:
        def e = thrown(Exception)
        rootCause(e).message == 'micronaut.data.graph.max-path-depth must be greater than zero, but was 0'
    }

    private static Throwable rootCause(Throwable e) {
        Throwable cause = e
        while (cause.cause != null && cause.cause != cause) {
            cause = cause.cause
        }
        return cause
    }
}
