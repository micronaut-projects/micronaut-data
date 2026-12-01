package io.micronaut.data.graph.runtime

import io.micronaut.context.ApplicationContext
import io.micronaut.core.convert.ConversionService
import io.micronaut.data.event.EntityEventListener
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.graph.runtime.entities.Actor
import io.micronaut.data.graph.runtime.entities.Animal
import io.micronaut.data.graph.runtime.entities.Creature
import io.micronaut.data.graph.runtime.entities.Dog
import io.micronaut.data.graph.runtime.entities.Director
import io.micronaut.data.graph.runtime.entities.Gadget
import io.micronaut.data.graph.runtime.entities.Person
import io.micronaut.data.graph.runtime.entities.Star
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.runtime.RuntimePersistentProperty
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Unroll

import java.util.function.Function

/**
 * Checks how nodes are mapped to entities, independently of a database.
 */
class GraphEntityMapperSpec extends Specification {

    @Shared
    // The label lookup reads no values, so the mapper needs no serde; reading the node itself is covered by the driver specs
    GraphEntityMapper mapper = new GraphEntityMapper(new TestEntityRegistry(), ConversionService.SHARED, Function.identity(), null)

    @Unroll
    void "a node labelled #labels is read as #expected.simpleName"() {
        expect:
        mapper.findEntityByLabels(labels) == expected

        where:
        labels                       | expected
        ['Person']                   | Person
        ['Actor', 'Person']          | Actor
        ['Person', 'Actor']          | Actor
        ['Person', 'Director']       | Director
        ['Star', 'Actor', 'Person']  | Star
        ['Person', 'Actor', 'Star']  | Star
        ['Person', 'Alien']          | Person
        ['Actor']                    | Actor
        ['Star']                     | Star
    }

    void "a node whose labels match no entity is reported"() {
        when:
        mapper.readNodeAs(node(['Alien']), Person)

        then:
        def e = thrown(DataAccessException)
        e.message.startsWith('Node with labels [Alien] is not a Person')

        when:
        mapper.readNodeAs(node(['Alien']), Actor)

        then:
        e = thrown(DataAccessException)
        e.message.startsWith('Node with labels [Alien] is not a Actor')

        when: 'nothing is requested'
        def properties = mapper.readNodeAs(node(['Alien']), Object)

        then:
        properties == [name: 'Keanu']
    }

    void "the most specific entity is chosen for a node that carries several labels"() {
        expect:
        mapper.findEntityByLabels(['Actor', 'Person']) == Actor
        mapper.findEntityByLabels(['Person']) == Person
    }

    void "a node of a more specific entity is read as the requested entity only when it is one"() {
        when:
        mapper.readNodeAs(node(['Person']), Actor)

        then:
        def e = thrown(DataAccessException)
        e.message.startsWith('Node with labels [Person] is not a Actor')
    }

    void "a schemaless property with the name of a declared property is rejected"() {
        given:
        def entity = mapper.getEntity(Gadget)
        def gadget = new Gadget(name: 'Phone', price: 500)
        gadget.attributes.colour = 'black'

        when:
        mapper.checkDynamicAttributes(entity, gadget)

        then:
        noExceptionThrown()

        when:
        gadget.attributes[key] = 1
        mapper.checkDynamicAttributes(entity, gadget)

        then:
        def e = thrown(DataAccessException)
        e.message == "Dynamic attribute [$key] of [Gadget] has the name of a declared property"

        where:
        key << ['price', 'name']
    }

    void "an abstract entity is never chosen for a node"() {
        expect:
        mapper.findEntityByLabels(['Creature']) == Animal
        mapper.findEntityByLabels(['Creature', 'Animal']) == Animal
        mapper.findEntityByLabels(['Creature', 'Animal', 'Dog']) == Dog
    }

    @Unroll
    void "a node labelled #labels requested as #requested.simpleName is read as #expected"() {
        expect:
        mapper.nodeEntityType(node(labels), requested) == expected

        where:
        labels                        | requested | expected
        ['Dog', 'Animal', 'Creature'] | Animal    | Dog
        ['Dog', 'Animal', 'Creature'] | Creature  | Dog
        ['Animal', 'Creature']        | Creature  | Animal
        ['Animal', 'Creature']        | Dog       | null
        // Actor declares the label of Person, but is not a Person
        ['Actor', 'Person']           | Person    | Person
        ['Actor', 'Person']           | Object    | Actor
        ['Alien']                     | Object    | null
    }

    void "a node is not read as an unrelated type"() {
        when:
        mapper.readNodeAs(node(['Person']), Runnable)

        then:
        def e = thrown(DataAccessException)
        e.message == 'No @Node entity of type Runnable is mapped to labels [Person]'

        expect: 'a map is the properties of the node'
        mapper.readNodeAs(node(['Alien']), Map) == [name: 'Keanu']
    }

    void "the entities of label sets are cached whatever the order of the labels, and the cache keeps answering once full"() {
        given:
        GraphEntityMapper fresh = new GraphEntityMapper(new TestEntityRegistry(), ConversionService.SHARED, Function.identity(), null)

        when:
        fresh.findEntityByLabels(['Person', 'Actor'])
        fresh.findEntityByLabels(['Actor', 'Person'])

        then:
        fresh.entitiesByLabels.size() == 1

        when: 'dynamic labels fill the cache'
        (0..<1100).each { fresh.findEntityByLabels(['Person', "Extra$it".toString()]) }

        then: 'the cached sets are still read from it, and the others are looked up'
        fresh.entitiesByLabels.size() == 1024
        fresh.findEntityByLabels(['Actor', 'Person']) == Actor
        fresh.findEntityByLabels(['Person', 'Extra5000']) == Person
        fresh.entitiesByLabels.size() == 1024

        when: 'an entry of the full cache answers before any lookup'
        fresh.entitiesByLabels.remove(Set.of('Person', 'Extra0'))
        fresh.entitiesByLabels.put(Set.of('Cached'), Optional.of(Dog))

        then:
        fresh.findEntityByLabels(['Cached']) == Dog
    }

    void "a dynamic label of the entity's own types is stored"() {
        given:
        def animal = new Animal(name: 'Rex')
        animal.labels = labels as Set

        expect:
        mapper.dynamicLabels(mapper.getEntity(Animal), animal) == expected

        where:
        labels                       | expected
        ['Rescued']                  | ['Rescued']
        // A subtype, and a label the entity declares
        ['Dog', 'Creature']          | ['Dog']
    }

    @Unroll
    void "a dynamic label #label of another entity is rejected"() {
        given:
        def animal = new Animal(name: 'Rex')
        animal.labels = ['Rescued', label] as Set

        when:
        mapper.dynamicLabels(mapper.getEntity(Animal), animal)

        then:
        def e = thrown(DataAccessException)
        e.message.startsWith("Label [$label] of [Animal] cannot be stored: it is a label of the @Node entity [")

        where:
        label << ['Person', 'Actor', 'Gadget']
    }

    void "a dynamic label of a subtype's sibling is rejected"() {
        given:
        def dog = new Dog(name: 'Rex')
        dog.labels = ['Person'] as Set

        when:
        mapper.dynamicLabels(mapper.getEntity(Dog), dog)

        then:
        thrown(DataAccessException)
    }

    void "a schemaless property without a name is rejected"() {
        given:
        def gadget = new Gadget(name: 'Phone', price: 500)
        gadget.attributes.put(null, 'black')

        when:
        mapper.writeProperties(mapper.getEntity(Gadget), gadget)

        then:
        def e = thrown(DataAccessException)
        e.message == 'Dynamic attribute of [Gadget] cannot be stored: its name is null'

        when:
        mapper.checkDynamicAttributes(mapper.getEntity(Gadget), gadget)

        then:
        e = thrown(DataAccessException)
        e.message == 'Dynamic attribute of [Gadget] cannot be stored: its name is null'
    }

    private static GraphNode node(List<String> labels) {
        return new GraphNode('4:abc:1', labels, [name: 'Keanu'])
    }

    private static final class TestEntityRegistry implements RuntimeEntityRegistry {
        private final Map<Class<?>, RuntimePersistentEntity<?>> entities = [:]

        @Override
        EntityEventListener<Object> getEntityEventListener() {
            throw new IllegalStateException()
        }

        @Override
        Object autoPopulateRuntimeProperty(RuntimePersistentProperty<?> persistentProperty, Object previousValue) {
            throw new IllegalStateException()
        }

        @Override
        <T> RuntimePersistentEntity<T> getEntity(Class<T> type) {
            RuntimeEntityRegistry registry = this
            return (RuntimePersistentEntity<T>) entities.computeIfAbsent(type, { Class entityType ->
                new RuntimePersistentEntity<Object>(entityType) {
                    @Override
                    protected RuntimePersistentEntity<Object> getEntity(Class<Object> nestedType) {
                        return registry.getEntity(nestedType)
                    }
                }
            })
        }

        @Override
        <T> RuntimePersistentEntity<T> newEntity(Class<T> type) {
            throw new IllegalStateException()
        }

        @Override
        ApplicationContext getApplicationContext() {
            throw new IllegalStateException()
        }
    }
}
