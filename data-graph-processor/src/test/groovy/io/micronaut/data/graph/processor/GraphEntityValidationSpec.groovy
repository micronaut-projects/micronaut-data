package io.micronaut.data.graph.processor

import io.micronaut.data.graph.processor.visitors.GraphIdentityVisitor
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import spock.lang.Unroll

/**
 * Checks the compile-time validation of graph entities and path finders.
 */
class GraphEntityValidationSpec extends AbstractGraphDataSpec {

    static final String FRIEND = '''
@Node
class Friend {
    @Id
    private String name;
    @Relationship("FRIENDS")
    private List<Friend> friends = new ArrayList<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Friend> getFriends() { return friends; }
    public void setFriends(List<Friend> friends) { this.friends = friends; }
}
'''

    void "a relationship entity needs a @TargetNode"() {
        when:
        buildRepository('test.CastRepository', '''
@Node
class Show {
    @Id
    private String title;
    @Relationship("APPEARED_IN")
    private List<Cameo> cameos = new ArrayList<>();

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public List<Cameo> getCameos() { return cameos; }
    public void setCameos(List<Cameo> cameos) { this.cameos = cameos; }
}

@RelationshipProperties
class Cameo {
    @RelationshipId
    private String id;
    private String scene;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
}

@TestGraphRepository
interface CastRepository extends CrudRepository<Show, String> {
}
''')

        then:
        def e = thrown(RuntimeException)
        e.message.contains('A @RelationshipProperties entity must declare the node at the other end of the relationship with @TargetNode: test.Cameo')
    }

    @Unroll
    void "an entity can have only one @#annotation property"() {
        when:
        buildRepository('test.ThingRepository', """
@Node
class Thing {
    @Id
    private String name;
    @$annotation
    private $type first;
    @$annotation
    private $type second;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public $type getFirst() { return first; }
    public void setFirst($type first) { this.first = first; }
    public $type getSecond() { return second; }
    public void setSecond($type second) { this.second = second; }
}

@TestGraphRepository
interface ThingRepository extends CrudRepository<Thing, String> {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("Only one property of an entity can be annotated with @$annotation, found [first] and [second]")

        where:
        annotation             | type
        'DynamicAttributes'    | 'Map<String, Object>'
        'DynamicRelationships' | 'Map<String, List<Object>>'
        'Labels'               | 'List<String>'
    }

    @Unroll
    void "#description that cannot appear in a query fails the build"() {
        when:
        buildRepository('test.BadRepository', """
@Node$node
class Bad {
    @Id
    private String name;
    @Relationship($relationship)
    private List<Bad> others = new ArrayList<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Bad> getOthers() { return others; }
    public void setOthers(List<Bad> others) { this.others = others; }
}

@TestGraphRepository
interface BadRepository extends CrudRepository<Bad, String> {
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("cannot appear in a graph query")

        where:
        description           | node                         | relationship
        'a label'             | '(labels = {"Bad", "B`ad"})' | '"KNOWS"'
        'an entity name'      | '("B\$ad")'                  | '"KNOWS"'
        'a relationship type' | ''                           | 'type = "KNO`WS"'
        'a relationship name' | ''                           | '"KNO\$WS"'
    }

    void "a primitive generated identifier names its wrapper type"() {
        expect:
        GraphIdentityVisitor.wrapper("char") == "Character"
        GraphIdentityVisitor.wrapper("int") == "Integer"
        GraphIdentityVisitor.wrapper("long") == "Long"
    }

    void "a path finder can have only one @PathLimit parameter"() {
        when:
        buildRepository('test.FriendRepository', """
import io.micronaut.data.graph.model.*;

$FRIEND

@TestGraphRepository
interface FriendRepository extends CrudRepository<Friend, String> {
    List<GraphPath<Friend>> findAllPathsByFriends(String from, String to, @PathLimit int maxDepth, @PathLimit int otherDepth);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains('Only one parameter can be annotated with @PathLimit, found [maxDepth] and [otherDepth]')
    }

    @Unroll
    void "path finder #method accepts the singular and the plural"() {
        given:
        def repository = buildRepository('test.FriendRepository', """
import io.micronaut.data.graph.model.*;

$FRIEND

@TestGraphRepository
interface FriendRepository extends CrudRepository<Friend, String> {
    @PathLimit(3)
    boolean existsPaths(String from, String to);
    boolean existsRelationships(String from, String to);
    @PathLimit(3)
    long countPath(String from, String to);
    long countRelationshipByFriends();
}
""")

        expect:
        getQuery(findMethod(repository, method)) == query

        where:
        method                       | query
        'existsPaths'                | 'MATCH (s:Friend), (e:Friend) WHERE s.name = $p0 AND e.name = $p1 AND s <> e MATCH p = shortestPath((s)-[*1..3]-(e)) RETURN true AS result LIMIT 1'
        'existsRelationships'        | 'MATCH (s:Friend)-[r]-(e:Friend) WHERE s.name = $p0 AND e.name = $p1 RETURN true AS result LIMIT 1'
        'countPath'                  | 'MATCH (s:Friend), (e:Friend) WHERE s.name = $p0 AND e.name = $p1 MATCH p = (s)-[*1..3]-(e) RETURN count(p) AS result'
        'countRelationshipByFriends' | 'MATCH (s:Friend)-[r:FRIENDS]->(e:Friend) RETURN count(r) AS result'
    }

    private static ExecutableMethod<?, ?> findMethod(BeanDefinition<?> definition, String name) {
        def method = definition.executableMethods.find { it.methodName == name }
        assert method != null: "No method $name"
        return method
    }
}
