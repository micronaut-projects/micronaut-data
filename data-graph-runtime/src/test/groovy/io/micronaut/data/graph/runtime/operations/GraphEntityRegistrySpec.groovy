package io.micronaut.data.graph.runtime.operations

import io.micronaut.context.ApplicationContext
import io.micronaut.data.exceptions.MappingException
import io.micronaut.data.graph.runtime.entities.Star
import io.micronaut.data.graph.runtime.entities.TenantNode
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * Checks the entities the graph operations use when they were compiled without the graph processor.
 */
class GraphEntityRegistrySpec extends Specification {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run()

    void "an entity with a tenant property is rejected when it is used"() {
        given:
        def registry = GraphEntityRegistry.of(context.getBean(RuntimeEntityRegistry))

        when:
        registry.getEntity(TenantNode)

        then:
        def e = thrown(MappingException)
        e.message.contains('@TenantId is not supported on graph entities')
        e.message.endsWith('TenantNode.tenant')

        when:
        registry.newEntity(TenantNode)

        then:
        thrown(MappingException)
    }

    void "other entities are returned by the registry it wraps"() {
        given:
        def delegate = context.getBean(RuntimeEntityRegistry)
        def registry = GraphEntityRegistry.of(delegate)

        expect:
        registry.getEntity(Star).is(delegate.getEntity(Star))
        GraphEntityRegistry.of(registry).is(registry)
        registry.applicationContext.is(context)
    }
}
