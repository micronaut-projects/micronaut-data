package io.micronaut.data.graph.processor

import io.micronaut.data.annotation.Query
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import spock.lang.Shared
import spock.lang.Unroll

class BuildOracleQuerySpec extends AbstractGraphDataSpec {

    static final String COLUMNS = 'n.title AS "n__ID_", n.title AS "n__title", \'Movie\' AS "n__LABEL_", n.tagline AS "n__tagline", n.released AS "n__released"'

    static final String PERSON_COLUMNS = 'n.id AS "n__ID_", n.id AS "n__id", \'Person\' AS "n__LABEL_", n.name AS "n__name", n.born AS "n__born"'

    @Shared
    BeanDefinition<?> sql

    @Shared
    BeanDefinition<?> paths

    @Shared
    BeanDefinition<?> moviePaths

    void setupSpec() {
        sql = buildRepository('test.SqlRepository', """
import io.micronaut.data.graph.model.*;

$MOVIES

@TestOracleRepository
@PropertyGraph(value = "movies")
interface SqlRepository extends GenericRepository<Movie, String> {
    Optional<Movie> findById(String id);
    List<Movie> findByReleasedGreaterThanOrderByReleased(int year);
    List<Movie> findByTitleStartsWithIgnoreCase(String prefix);
    List<Movie> findByTitleContains(String part);
    long countByReleasedLessThan(int year);
    boolean existsByTitle(String title);
    List<Movie> findByDirectorsName(String name);
    List<Movie> findByRolesRolesIsNotNull();
    List<Movie> findByRolesIsNotNull();
    List<Movie> findByRoles(Role role);
    List<Movie> findByRolesPerson(Person person);
    @Join(value = "directors", type = Join.Type.INNER)
    List<Movie> findByTitle(String title);
    @Join(value = "directors", type = Join.Type.INNER)
    long countByTitle(String title);
    @Join(value = "directors", type = Join.Type.INNER)
    List<String> findTitleByReleased(Integer released);
    List<String> findTitleByReleasedGreaterThan(int released);
    Integer findMaxReleased();
    List<MovieSummary> findByReleasedLessThan(Integer released);
    List<Movie> findByTitleEndsWith(String suffix);
    List<Movie> findByReleasedIn(List<Integer> years);
    Movie findByTitleAndReleased(String title, Integer released);
    List<Movie> findByReleasedBetween(int from, int to);
    List<Movie> findByReleasedNotIn(List<Integer> years);
    List<Movie> findByDescriptionIsNull();
    List<Movie> findByTitleOrDescription(String title, String description);
    List<Movie> findByRolesIsNotEmpty();
    void updateReleased(@Id String title, Integer released);
    void deleteByReleasedLessThan(Integer released);
    List<Movie> findTop3OrderByReleasedDesc();
    Page<Movie> findByReleasedGreaterThan(Integer released, Pageable pageable);
    List<Movie> findAll();
    long count();
    void deleteById(String id);
    @Join(value = "directors", type = Join.Type.INNER)
    Page<Movie> findByReleasedGreaterThanEquals(Integer released, Pageable pageable);
    @Join(value = "directors", type = Join.Type.LEFT)
    Page<Movie> findByReleasedLessThanEquals(Integer released, Pageable pageable);
    @Query("SELECT title FROM GRAPH_TABLE (movies MATCH (m IS Movie) WHERE m.released > \$year AND m.released < \$year + 10 COLUMNS (m.title AS title))")
    List<String> titles(int year);
    @PathLimit(2)
    List<GraphPath<Movie>> findAllPathsByRolesOrDirectors(String from, String to);
    @Query("SELECT COUNT(*) AS result FROM v\$session WHERE sid = \$sid AND path <> 'C:\\\\' -- see \$ticket")
    long sessions(long sid);
}
""")
        paths = buildRepository('test.PathRepository', """
import io.micronaut.data.graph.model.*;

$MOVIES

@TestOracleRepository
@PropertyGraph(value = "people")
interface PathRepository extends GenericRepository<Person, String> {
    @PathLimit(5)
    boolean existsPathByMentor(String from, String to);
    @PathLimit(5)
    long countPaths(String from, String to);
    @PathLimit(5)
    long countPathsByMentor(String from, String to, @PathLimit int depth);
    @PathLimit(5)
    List<GraphPath<Person>> findAllPathsByMentor(String from, String to);
    List<GraphRelationship<Person, Person>> findRelationshipsByMentor(String from, String to);
    @PathLimit(5)
    boolean existsPathByMentor(String from, String to, @PathDirection Direction direction);
    List<GraphRelationship<Person, Person>> findRelationshipsByMentor(String from, String to, @PathDirection Direction direction);
}
""")
        moviePaths = buildRepository('test.MoviePathRepository', """
import io.micronaut.data.graph.model.*;

$MOVIES

@TestOracleRepository
@PropertyGraph(value = "movies")
interface MoviePathRepository extends GenericRepository<Movie, String> {
    long countRelationshipsByDirectors();
    boolean existsRelationshipByDirectorsBetweenTitleAndName(String title, String name);
    List<GraphRelationship<Person, Movie>> findRelationshipsByDirectors(String title, String director);
    long countRelationshipsByDirectors(@PathDirection Direction direction);
    List<GraphRelationship<Person, Movie>> findRelationshipsByDirectors(String title, String director, @PathDirection Direction direction);
    @PathDirection(Direction.UNDIRECTED)
    boolean existsRelationshipByDirectors();
    boolean existsRelationshipByDirectorsBetweenReleasedAndId(int released, String director);
}
""")
        sqlPeople = buildRepository('test.SqlPersonRepository', """
$MOVIES

@TestOracleRepository
@PropertyGraph(value = "people")
interface SqlPersonRepository extends GenericRepository<Person, String> {
    List<Person> findByMentorName(String name);
    List<Person> findByMentor(Person mentor);
    Optional<Person> findByName(String name);
    Optional<Person> findById(String id);
}
""")
        outside = buildRepository('test.OutsideRepository', """
$MOVIES

@TestOracleRepository
@PropertyGraph("movies")
interface OutsideRepository extends GenericRepository<Movie, String> {
    List<Movie> findByDirectorsIsEmpty();
    List<Movie> findByDirectorsIdIsEmpty();
    List<Movie> findByRolesIsNull();
    List<Movie> findByTitleAndDirectorsIsEmpty(String title);
    List<Movie> findByDirectorsNameAndRolesIsEmpty(String name);
    long countByDirectorsIsEmpty();
    List<Movie> findByReleasedOrderByDirectorsBorn(Integer released);
    List<Movie> findByDirectorsNameOrderByDirectorsBornDesc(String name);
}
""")
    }

    @Shared
    BeanDefinition<?> outside

    @Shared
    BeanDefinition<?> sqlPeople

    @Unroll
    void "test SQL/PGQ for #method"() {
        expect:
        getQuery(findMethod(sql, method, arity)) == query

        where:
        method                                     | arity | query
        'findById'                                 | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title = ?) COLUMNS ($COLUMNS))"
        'findAll'                                  | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS))"
        'count'                                    | 0     | 'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS (n.title AS "c0"))'
        'findByReleasedGreaterThanOrderByReleased' | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released > ?) COLUMNS ($COLUMNS)) ORDER BY \"n__released\" ASC"
        'findByTitleAndReleased'                   | 2     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title = ? AND n.released = ?) COLUMNS ($COLUMNS))"
        'findByReleasedBetween'                    | 2     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE ((n.released BETWEEN ? AND ?)) COLUMNS ($COLUMNS))"
        'findByReleasedIn'                         | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released IN (?)) COLUMNS ($COLUMNS))"
        'findByReleasedNotIn'                      | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (NOT (n.released IN (?))) COLUMNS ($COLUMNS))"
        'findByDescriptionIsNull'                  | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.tagline IS NULL) COLUMNS ($COLUMNS))"
        'findByTitleOrDescription'                 | 2     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title = ? OR n.tagline = ?) COLUMNS ($COLUMNS))"
        'findByTitleStartsWithIgnoreCase'          | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (LOWER(n.title) LIKE LOWER(REPLACE(REPLACE(REPLACE(?, '\\', '\\\\'), '%', '\\%'), '_', '\\_')) || '%' ESCAPE '\\') COLUMNS ($COLUMNS))"
        'findByTitleContains'                      | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title LIKE '%' || REPLACE(REPLACE(REPLACE(?, '\\', '\\\\'), '%', '\\%'), '_', '\\_') || '%' ESCAPE '\\') COLUMNS ($COLUMNS))"
        'findByTitleEndsWith'                      | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title LIKE '%' || REPLACE(REPLACE(REPLACE(?, '\\', '\\\\'), '%', '\\%'), '_', '\\_') ESCAPE '\\') COLUMNS ($COLUMNS))"
        'countByReleasedLessThan'                  | 1     | 'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released < ?) COLUMNS (n.title AS "c0"))'
        'existsByTitle'                            | 1     | 'SELECT TRUE AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title = ?) COLUMNS (n.title AS "c0")) FETCH NEXT 1 ROWS ONLY'
        'findByDirectorsName'                      | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (a0.name = ?) COLUMNS (n.title AS \"f0\")))"
        'findByRolesIsNotEmpty'                    | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) WHERE (ar0.id IS NOT NULL) COLUMNS (n.title AS \"f0\")))"
        'findByRolesRolesIsNotNull'                | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) WHERE (ar0.roles IS NOT NULL) COLUMNS (n.title AS \"f0\")))"
        'findByRolesIsNotNull'                     | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) WHERE (ar0.id IS NOT NULL) COLUMNS (n.title AS \"f0\")))"
        'findByRoles'                              | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) WHERE (ar0.id = ?) COLUMNS (n.title AS \"f0\")))"
        'findByRolesPerson'                        | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) WHERE (a0.id = ?) COLUMNS (n.title AS \"f0\")))"
        'findByTitle'                              | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (n.title = ?) COLUMNS (n.title AS \"f0\")))"
        'countByTitle'                             | 1     | "SELECT COUNT(DISTINCT \"c0\") AS \"result\" FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS (n.title AS \"c0\")) WHERE \"c0\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (n.title = ?) COLUMNS (n.title AS \"f0\")))"
        'findTitleByReleased'                      | 1     | "SELECT \"c0\" AS \"title\" FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS (n.title AS \"c0\")) WHERE \"c0\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (n.released = ?) COLUMNS (n.title AS \"f0\")))"
        'findTitleByReleasedGreaterThan'           | 1     | 'SELECT "c0" AS "title" FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released > ?) COLUMNS (n.title AS "c0"))'
        'findMaxReleased'                          | 0     | 'SELECT MAX("c0") AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS (n.released AS "c0"))'
        'findByReleasedLessThan'                   | 1     | 'SELECT "c0" AS "title", "c1" AS "released" FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released < ?) COLUMNS (n.title AS "c0", n.released AS "c1"))'
        'findTop3OrderByReleasedDesc'              | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) ORDER BY \"n__released\" DESC FETCH NEXT 3 ROWS ONLY"
        'updateReleased'                           | 2     | 'UPDATE "MOVIE" SET "RELEASED"=? WHERE ("TITLE" = ?)'
        'deleteByReleasedLessThan'                 | 1     | 'DELETE  FROM "MOVIE"  WHERE ("RELEASED" < ?)'
        'deleteById'                               | 1     | 'DELETE  FROM "MOVIE"  WHERE ("TITLE" = ?)'
    }

    void "test the count query of a pageable finder"() {
        given:
        def sqlPage = findMethod(sql, 'findByReleasedGreaterThan', 2)

        expect:
        getQuery(sqlPage) == "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released > ?) COLUMNS ($COLUMNS))"
        sqlPage.annotationMetadata.stringValue(Query, 'countQuery').get() == 'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released > ?) COLUMNS (n.title AS "c0"))'
    }

    @Unroll
    void "test SQL/PGQ person query for #method"() {
        expect:
        getQuery(findMethod(sqlPeople, method, 1)) == query

        where:
        method               | query
        'findById'           | "SELECT * FROM GRAPH_TABLE (people MATCH (n IS Person) WHERE (n.id = ?) COLUMNS ($PERSON_COLUMNS))"
        'findByName'         | "SELECT * FROM GRAPH_TABLE (people MATCH (n IS Person) WHERE (n.name = ?) COLUMNS ($PERSON_COLUMNS))"
        'findByMentorName'   | "SELECT * FROM GRAPH_TABLE (people MATCH (n IS Person) COLUMNS ($PERSON_COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (people MATCH (n IS Person), (n) -[IS FOLLOWS]-> (a0 IS Person) WHERE (a0.name = ?) COLUMNS (n.id AS \"f0\")))"
        'findByMentor'       | "SELECT * FROM GRAPH_TABLE (people MATCH (n IS Person) COLUMNS ($PERSON_COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (people MATCH (n IS Person), (n) -[IS FOLLOWS]-> (a0 IS Person) WHERE (a0.id = ?) COLUMNS (n.id AS \"f0\")))"
    }

    void "test writes are compiled to SQL for the vertex table"() {
        when:
        def repository = buildRepository('test.AccountRepository', '''
@Node(value = "accounts", labels = "Account")
class Account {
    @Id
    private Long id;
    private String name;
    @Relationship("TRANSFERS")
    private List<Account> transfers = new ArrayList<>();
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Account> getTransfers() { return transfers; }
    public void setTransfers(List<Account> transfers) { this.transfers = transfers; }
}

@TestOracleRepository
@PropertyGraph(value = "bank_graph")
interface AccountRepository extends CrudRepository<Account, Long> {
}
''')
        def queries = repository.executableMethods.collectEntries { m ->
            [(m.methodName + m.argumentTypes*.simpleName): m.annotationMetadata.stringValue(Query).orElse(null)]
        }

        then:
        queries['save[Account]'] == 'INSERT INTO "ACCOUNTS" ("NAME","ID") VALUES (?,?)'
        queries['update[Account]'] == 'UPDATE "ACCOUNTS" SET "NAME"=? WHERE ("ID" = ?)'
        queries['deleteById[Long]'] == 'DELETE  FROM "ACCOUNTS"  WHERE ("ID" = ?)'
        queries['findById[Long]'].contains('GRAPH_TABLE (bank_graph MATCH (n IS Account) WHERE (n.id = ?)')
    }

    static final String SINGLE_RELATIONSHIP = '''
@Node(value = "accounts", labels = "Account")
class Account {
    @Id
    private Long id;
    private String name;
    @Relationship("REFERRED_BY")
    private Account referrer;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Account getReferrer() { return referrer; }
    public void setReferrer(Account referrer) { this.referrer = referrer; }
}
'''

    void "test writes leave a single relationship out of the vertex table"() {
        when:
        def repository = buildRepository('test.AccountRepository', SINGLE_RELATIONSHIP + '''
@TestOracleRepository
@PropertyGraph(value = "bank_graph")
interface AccountRepository extends CrudRepository<Account, Long> {
    String updateReturningName(Account account);
    String deleteReturningName(Account account);
}
''')
        def queries = repository.executableMethods.collectEntries { m ->
            [(m.methodName + m.argumentTypes*.simpleName): m.annotationMetadata.stringValue(Query).orElse(null)]
        }

        then:
        queries['save[Account]'] == 'INSERT INTO "ACCOUNTS" ("NAME","ID") VALUES (?,?)'
        queries['update[Account]'] == 'UPDATE "ACCOUNTS" SET "NAME"=? WHERE ("ID" = ?)'
        queries['updateReturningName[Account]'] == 'BEGIN UPDATE "ACCOUNTS" SET "NAME"=? WHERE ("ID" = ?) RETURNING "NAME" INTO ?; END;'
        queries['deleteReturningName[Account]'] == 'BEGIN DELETE  FROM "ACCOUNTS"  WHERE ("ID" = ?) RETURNING "NAME" INTO ?; END;'
    }

    void "test the update of a node that has only an id and a single relationship sets the id"() {
        when:
        def repository = buildRepository('test.TraineeRepository', '''
@Node(value = "trainees", labels = "Trainee")
class Trainee {
    @Id
    private Long id;
    @Relationship("MENTORED_BY")
    private Trainee mentor;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Trainee getMentor() { return mentor; }
    public void setMentor(Trainee mentor) { this.mentor = mentor; }
}

@TestOracleRepository
@PropertyGraph(value = "trainee_graph")
interface TraineeRepository extends CrudRepository<Trainee, Long> {
}
''')
        def update = repository.executableMethods.find { it.methodName == 'update' }

        then:
        getQuery(update) == 'UPDATE "TRAINEES" SET "ID"=? WHERE ("ID" = ?)'
        getParameterProperties(update) == ['id', 'id']
    }

    @Unroll
    void "test #method is rejected"() {
        when:
        buildRepository('test.AccountRepository', SINGLE_RELATIONSHIP + """
@TestOracleRepository
@PropertyGraph(value = "bank_graph")
interface AccountRepository extends GenericRepository<Account, Long> {
    $method;
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains(message)

        where:
        method                                    | message
        'void update(@Id Long id, Account referrer)' | 'Cannot update the relationship [referrer]'
        'Account insertReturning(Account account)'   | 'Cannot return the entity [test.Account] from a write'
        'Account updateReturning(Account account)'   | 'Cannot return the entity [test.Account] from a write'
        'Account deleteReturning(Account account)'   | 'Cannot return the entity [test.Account] from a write'
    }

    @Unroll
    void "test the page and its total of #method agree on the join"() {
        given:
        def m = findMethod(sql, method)

        expect:
        getQuery(m) == query
        m.annotationMetadata.stringValue(Query, 'countQuery').get() == countQuery

        where:
        method                            | query                                                                                                                       | countQuery
        'findByReleasedGreaterThanEquals' | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (n.released >= ?) COLUMNS (n.title AS \"f0\")))" | 'SELECT COUNT(DISTINCT "c0") AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS (n.title AS "c0")) WHERE "c0" IN (SELECT "f0" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (n.released >= ?) COLUMNS (n.title AS "f0")))'
        'findByReleasedLessThanEquals'    | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released <= ?) COLUMNS ($COLUMNS))" | 'SELECT COUNT(DISTINCT "c0") AS "result" FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released <= ?) COLUMNS (n.title AS "c0"))'
    }

    void "test a relationship entity criterion binds the identifier of what it compares"() {
        expect:
        getParameterProperties(findMethod(sql, 'findByRoles')) == ['roles']
        getParameterProperties(findMethod(sql, 'findByRolesPerson')) == ['roles.person']
    }

    void "test a criterion on a relationship entity without an id compares the target node"() {
        given:
        def repository = buildRepository('test.CastRepository', """
$MOVIES

@RelationshipProperties
class Cameo {
    @TargetNode
    private Person person;
    public Person getPerson() { return person; }
    public void setPerson(Person person) { this.person = person; }
}

@Node
class Cast {
    @Id
    private String id;
    @Relationship(type = "APPEARS_IN", direction = Direction.INCOMING)
    private List<Cameo> cameos = new ArrayList<>();
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public List<Cameo> getCameos() { return cameos; }
    public void setCameos(List<Cameo> cameos) { this.cameos = cameos; }
}

@TestOracleRepository
@PropertyGraph(value = "movies")
interface CastRepository extends GenericRepository<Cast, String> {
    List<Cast> findByCameosIsNotNull();
}
""")

        expect:
        getQuery(findMethod(repository, 'findByCameosIsNotNull')).contains('(n) <-[ar0 IS APPEARS_IN]- (a0 IS Person) WHERE (a0.id IS NOT NULL)')
    }

    void "test explicit queries take positional parameters"() {
        given:
        def method = findMethod(sql, 'titles')

        expect:
        method.annotationMetadata.stringValue(Query, 'rawQuery').get() == 'SELECT title FROM GRAPH_TABLE (movies MATCH (m IS Movie) WHERE m.released > ? AND m.released < ? + 10 COLUMNS (m.title AS title))'
        // Bound by position, as SQL repositories are: the runtime names them p0 and p1
        getParameterNames(method) == ['', '']
    }

    void "test a dollar inside a name, a SQL comment and a backslash in a literal are not parameters"() {
        given:
        def method = findMethod(sql, 'sessions')

        expect:
        def rawQuery = method.annotationMetadata.stringValue(Query, 'rawQuery').get()
        rawQuery.startsWith("SELECT COUNT(*) AS result FROM v\$session WHERE sid = ? AND path <> 'C:\\")
        rawQuery.endsWith("' -- see \$ticket")

        and: "only the sid is bound"
        method.annotationMetadata.getAnnotation(io.micronaut.data.intercept.annotation.DataMethod)
            .getAnnotations(io.micronaut.data.intercept.annotation.DataMethod.META_MEMBER_PARAMETERS, io.micronaut.data.intercept.annotation.DataMethodQueryParameter)
            *.intValue(io.micronaut.data.intercept.annotation.DataMethodQueryParameter.META_MEMBER_PARAMETER_INDEX)*.asInt == [0]
    }

    void "test names that need quoting use double quotes"() {
        given:
        def repository = buildRepository('test.QuotedRepository', """
@Node("Movie Node")
class Quoted {
    @Id
    private String title;
    @MappedProperty("first name")
    private String firstName;
    @Relationship(type = "ACTED IN", direction = Direction.INCOMING)
    private List<Quoted> cast = new ArrayList<>();

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getFirstName() { return firstName; }
    public void setFirstName(String firstName) { this.firstName = firstName; }
    public List<Quoted> getCast() { return cast; }
    public void setCast(List<Quoted> cast) { this.cast = cast; }
}

@TestOracleRepository
@PropertyGraph(value = "movies")
interface QuotedRepository extends GenericRepository<Quoted, String> {
    List<Quoted> findByFirstName(String name);
    List<Quoted> findByCastTitle(String title);
}
""")

        expect:
        getQuery(findMethod(repository, 'findByFirstName')).contains('MATCH (n IS "Movie Node") WHERE (n."first name" = ?)')
        getQuery(findMethod(repository, 'findByCastTitle')).contains('MATCH (n IS "Movie Node"), (n) <-[IS "ACTED IN"]- (a0 IS "Movie Node") WHERE (a0.title = ?)')
    }

    void "test a property graph name must be a plain identifier"() {
        when:
        buildRepository('test.HostileGraphRepository', """
$MOVIES

@TestOracleRepository
@PropertyGraph("movies MATCH (x) COLUMNS (1 AS y)) --")
interface HostileGraphRepository extends GenericRepository<Movie, String> {
    long countByReleasedLessThan(int year);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains('is not a plain identifier')
    }

    void "test a repository without the name of its property graph is rejected"() {
        when:
        buildRepository('test.UnnamedGraphRepository', """
$MOVIES

@TestOracleRepository
@PropertyGraph("")
interface UnnamedGraphRepository extends GenericRepository<Movie, String> {
    long countByReleasedLessThan(int year);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains('does not name its property graph')
    }

    void "test a node without an identifier is rejected"() {
        when:
        buildRepository('test.NoIdRepository', """
@Node
class Anonymous {
    private String name;
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

@TestOracleRepository
@PropertyGraph("movies")
interface NoIdRepository extends GenericRepository<Anonymous, String> {
    long countByName(String name);
}
""")

        then: "the build fails with a message rather than a NullPointerException"
        def e = thrown(RuntimeException)
        e.message.contains("doesn't have an identity") || e.message.contains('has no identifier')
    }

    void "test SQL/PGQ path finders"() {
        expect: "the shortest kinds exclude the empty path from a node to itself, as the Cypher builder does"
        getQuery(findMethod(paths, 'existsPathByMentor', 2)) ==
            'SELECT 1 AS "result" FROM GRAPH_TABLE (people MATCH (s IS Person) -[e IS FOLLOWS]->{1,5} (t IS Person) WHERE s.id = ? AND t.id = ? AND s.id <> t.id AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0")) FETCH NEXT 1 ROWS ONLY'

        and: "all paths from a node to itself are its cycles, each taking an edge once, as a Cypher path does"
        getQuery(findMethod(paths, 'countPaths')) ==
            'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (people MATCH (s IS Person) -[e]-{1,5} (t IS Person) WHERE s.id = ? AND t.id = ? AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0"))'

        and: "a @PathLimit argument is rendered by the runtime in place of the token, over the depth of the annotation"
        getQuery(findMethod(paths, 'countPathsByMentor')) ==
            'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (people MATCH (s IS Person) -[e IS FOLLOWS]->{1,$__pathLimit} (t IS Person) WHERE s.id = ? AND t.id = ? AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0"))'

        and: "the steps of every path are rows, numbered by their match and position"
        def allPaths = getQuery(findMethod(paths, 'findAllPathsByMentor'))
        allPaths.startsWith('SELECT * FROM GRAPH_TABLE (people MATCH (s IS Person) -[e IS FOLLOWS]->{1,5} (t IS Person) WHERE s.id = ? AND t.id = ? AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) ONE ROW PER STEP (v1, x, v2) COLUMNS (MATCHNUM() AS "p__M_", ELEMENT_NUMBER(x) AS "p__I_", ')
        allPaths.endsWith(''''FOLLOWS' AS "x__TYPE_")) ORDER BY "p__M_", "p__I_"''')

        and: "a path over several relationship types tests the label of each step, and reads the direction and the relationship entity of it"
        getQuery(findMethod(sql, 'findAllPathsByRolesOrDirectors')).endsWith('''CASE WHEN x IS LABELED ACTED_IN THEN 'ACTED_IN' WHEN x IS LABELED DIRECTED THEN 'DIRECTED' END AS "x__TYPE_", CASE WHEN v1 IS SOURCE OF x THEN 1 ELSE 0 END AS "x__FORWARD_", x.id AS "x__ID_", x.roles AS "x__roles")) ORDER BY "p__M_", "p__I_"''')
    }

    void "test relationship finders bind the source and destination of the edge"() {
        when:
        def repository = buildRepository('test.FollowerRepository', """
import io.micronaut.data.graph.model.*;

@Node
class Follower {
    @Id
    private String id;
    @Relationship(type = "FOLLOWS", direction = Direction.INCOMING)
    private List<Follower> followers = new ArrayList<>();
    @Relationship(type = "KNOWS", direction = Direction.UNDIRECTED)
    private List<Follower> known = new ArrayList<>();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public List<Follower> getFollowers() { return followers; }
    public void setFollowers(List<Follower> followers) { this.followers = followers; }
    public List<Follower> getKnown() { return known; }
    public void setKnown(List<Follower> known) { this.known = known; }
}

@TestOracleRepository
@PropertyGraph(value = "people")
interface FollowerRepository extends GenericRepository<Follower, String> {
    List<GraphRelationship<Follower, Follower>> findRelationshipsByFollowers(String from, String to);
    List<GraphRelationship<Follower, Follower>> findRelationshipsByKnown(String from, String to);
}
""")

        then: "s stays the source of an incoming edge, bound to the far end"
        getQuery(findMethod(repository, 'findRelationshipsByFollowers')).contains(
            "MATCH (t IS Follower) <-[r IS FOLLOWS]- (s IS Follower) WHERE t.id = ? AND s.id = ?")

        and: "an undirected edge with both ends known is matched either way"
        getQuery(findMethod(repository, 'findRelationshipsByKnown')).contains(
            "MATCH (s IS Follower) -[r IS KNOWS]- (t IS Follower) WHERE s.id = ? AND t.id = ?")

        and: "the rows say which end of an undirected edge is its source"
        getQuery(findMethod(repository, 'findRelationshipsByKnown')).contains('CASE WHEN s IS SOURCE OF r THEN 1 ELSE 0 END AS "r__FORWARD_"')
        !getQuery(findMethod(repository, 'findRelationshipsByFollowers')).contains('r__FORWARD_')
    }

    void "test path finders with a direction argument"() {
        expect:
        getQuery(findMethod(paths, 'existsPathByMentor', 3)) ==
            'SELECT 1 AS "result" FROM GRAPH_TABLE (people MATCH (s IS Person) $__pathLeft[e IS FOLLOWS]$__pathRight{1,5} (t IS Person) WHERE s.id = ? AND t.id = ? AND s.id <> t.id AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0")) FETCH NEXT 1 ROWS ONLY'
        getQuery(findMethod(moviePaths, 'countRelationshipsByDirectors', 1)).contains(
            'MATCH (s IS Movie) $__pathLeft[r IS DIRECTED]$__pathRight (t IS Person)')
    }

    void "test relationship finders between movies and people"() {
        expect:
        getQuery(findMethod(moviePaths, 'countRelationshipsByDirectors', 0)).startsWith(
            'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (movies MATCH (s IS Movie) <-[r IS DIRECTED]- (t IS Person) COLUMNS (')
        getQuery(findMethod(moviePaths, 'existsRelationshipByDirectorsBetweenTitleAndName')).startsWith(
            'SELECT 1 AS "result" FROM GRAPH_TABLE (movies MATCH (s IS Movie) <-[r IS DIRECTED]- (t IS Person) WHERE s.title = ? AND t.name = ? COLUMNS (')
        getQuery(findMethod(moviePaths, 'existsRelationshipByDirectorsBetweenTitleAndName')).endsWith(' FETCH NEXT 1 ROWS ONLY')

        and: "the relationship is matched from the movie, with s bound to the first argument"
        def found = getQuery(findMethod(moviePaths, 'findRelationshipsByDirectors', 2))
        found.contains('MATCH (t IS Movie) <-[r IS DIRECTED]- (s IS Person)')
        found.contains('s.id AS "s__ID_"')
        found.contains('t.title AS "t__ID_"')
        found.contains('\'DIRECTED\' AS "r__TYPE_"')

        and: "a direction argument leaves s at the first argument, and the rows ask the edge for its source"
        def directed = getQuery(findMethod(moviePaths, 'findRelationshipsByDirectors', 3))
        directed.contains('MATCH (s IS Movie) \$__pathLeft[r IS DIRECTED]\$__pathRight (t IS Person)')
        directed.contains('CASE WHEN s IS SOURCE OF r THEN 1 ELSE 0 END AS "r__FORWARD_"')
        getQuery(findMethod(paths, 'findRelationshipsByMentor', 3)).contains('CASE WHEN s IS SOURCE OF r THEN 1 ELSE 0 END AS "r__FORWARD_"')

        and: "an undirected finder between different entities without endpoints stays undirected"
        getQuery(findMethod(moviePaths, 'existsRelationshipByDirectors', 0)).contains('MATCH (s IS Movie) -[r IS DIRECTED]- (t IS Person)')

        and: "the end node is matched by its own identity"
        getQuery(findMethod(moviePaths, 'existsRelationshipByDirectorsBetweenReleasedAndId', 2)).contains(
            '(s IS Movie) <-[r IS DIRECTED]- (t IS Person) WHERE s.released = ? AND t.id = ?')
    }

    @Unroll
    void "test unsupported #description"() {
        when:
        buildRepository('test.UnsupportedRepository', """
import io.micronaut.data.graph.model.*;

$MOVIES

@TestOracleRepository
@PropertyGraph("movies")
interface UnsupportedRepository extends GenericRepository<Movie, String> {
    $method
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains(message)

        where:
        description            | method                                                              | message
        'IsNull on a nested to-one relationship' | 'List<Movie> findByDirectorsMentorIsNull();'                        | 'only supported for Oracle property graphs on a relationship of the queried node'
        'IsEmpty on a relationship in OR' | 'List<Movie> findByTitleOrDirectorsIsEmpty(String title);'          | 'not inside OR or NOT'
        'fetch joins'          | '@Join("directors") List<Movie> findByReleased(Integer released);' | 'not supported for Oracle property graphs'
        'shortest paths in SQL/PGQ' | '@PathLimit(3) Optional<GraphPath<Movie>> findShortestPath(String from, String to);' | 'Shortest paths are not supported by the SQL/PGQ dialect'
        'any-type paths in SQL/PGQ' | '@PathLimit(3) List<GraphPath<Movie>> findAllPaths(String from, String to);' | 'Paths over any relationship type are not supported by the SQL/PGQ dialect'
        'unbounded paths'      | 'Optional<GraphPath<Movie>> findShortestPath(String from, String to);' | 'need a maximum depth'
        'relationship entities' | 'List<Role> findRelationshipsByRoles(String title, String person);'  | 'return GraphRelationship, not the relationship entity'
        'paths to another entity' | '@PathLimit(3) boolean existsPathToPerson(String title, String person);' | 'the end node cannot be a'
        'array contains'       | 'List<Movie> findByRolesRolesArrayContains(String role);'          | 'ArrayContains is not supported'
    }

    void "test schemaless properties are read from a JSON column"() {
        when:
        def repository = buildRepository('test.PetRepository', """
import io.micronaut.data.graph.annotation.DynamicAttributes;
import java.util.Map;

@Node
class Pet {
    @Id
    private String name;
    @DynamicAttributes
    private Map<String, Object> attributes;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Map<String, Object> getAttributes() { return attributes; }
    public void setAttributes(Map<String, Object> attributes) { this.attributes = attributes; }
}

@TestOracleRepository
@PropertyGraph(value = "pets")
interface PetRepository extends GenericRepository<Pet, String> {
    List<Pet> findByName(String name);
}
""")

        then:
        getQuery(findMethod(repository, 'findByName')) == '''SELECT * FROM GRAPH_TABLE (pets MATCH (n IS Pet) WHERE (n.name = ?) COLUMNS (n.name AS "n__ID_", n.name AS "n__name", 'Pet' AS "n__LABEL_", n.attributes AS "n__DYN_"))'''
    }

    void "test a relationship entity without an id is compared through its target node only"() {
        given:
        def source = { String method -> """
$MOVIES

@RelationshipProperties
class Walkon {
    @TargetNode
    private Person person;
    public Person getPerson() { return person; }
    public void setPerson(Person person) { this.person = person; }
}

@Node
class Sitcom {
    @Id
    private Long id;
    @Relationship(type = "WALKED_ON", direction = Direction.INCOMING)
    private List<Walkon> walkons = new ArrayList<>();
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public List<Walkon> getWalkons() { return walkons; }
    public void setWalkons(List<Walkon> walkons) { this.walkons = walkons; }
}

@TestOracleRepository
@PropertyGraph("sitcoms")
interface SitcomRepository extends GenericRepository<Sitcom, Long> {
    $method
}
""" }

        expect:
        getQuery(findMethod(buildRepository('test.SitcomRepository', source('List<Sitcom> findByWalkonsPerson(Person person);')), 'findByWalkonsPerson'))
            .contains('(n) <-[ar0 IS WALKED_ON]- (a0 IS Person) WHERE (a0.id = ?)')

        when:
        buildRepository('test.SitcomRepository', source('List<Sitcom> findByWalkons(Walkon walkon);'))

        then:
        def e = thrown(RuntimeException)
        e.message.contains('Cannot compare [walkons] with a value, as the relationship entity [Walkon] has no @Id or @RelationshipId property')
    }

    void "test an undirected relationship finder between entities that share a label matches a relationship once"() {
        when:
        def repository = buildRepository('test.GuestRepository', """
import io.micronaut.data.graph.model.*;

@Node(labels = {"Host", "Guest"})
record Host(@Id Long id) {
}

@Node
record Guest(@Id Long id, @Relationship(type = "MET", direction = Direction.UNDIRECTED) List<Host> hosts) {
}

@TestOracleRepository
@PropertyGraph("guests")
interface GuestRepository extends GenericRepository<Guest, Long> {
    long countRelationshipsByHosts();
    List<GraphRelationship<Guest, Host>> findRelationshipsByHosts(Long from, Long to);
}
""")

        then:
        getQuery(findMethod(repository, 'countRelationshipsByHosts')) ==
            'SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (guests MATCH (s IS Guest) -[r IS MET]- (t IS Host) WHERE (s IS SOURCE OF r OR NOT (s IS LABELED Host AND t IS LABELED Guest)) COLUMNS (s.id AS "c0"))'

        and: "both ends are known, so the relationship is matched once"
        getQuery(findMethod(repository, 'findRelationshipsByHosts')).contains('-[r IS MET]- (t IS Host) WHERE s.id = ? AND t.id = ? COLUMNS')
    }

    @Unroll
    void "test SQL/PGQ tests the absence of a relationship and sorts on it outside GRAPH_TABLE for #method"() {
        expect:
        getQuery(findMethod(outside, method, arity)) == query

        where:
        method                                     | arity | query
        'findByDirectorsIsEmpty'                   | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" NOT IN (SELECT \"r0_0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) COLUMNS (n.title AS \"r0_0\")))"
        'findByDirectorsIdIsEmpty'                 | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" NOT IN (SELECT \"r0_0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) COLUMNS (n.title AS \"r0_0\")))"
        'findByRolesIsNull'                        | 0     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" NOT IN (SELECT \"r0_0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) COLUMNS (n.title AS \"r0_0\")))"
        'findByTitleAndDirectorsIsEmpty'           | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.title = ?) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" NOT IN (SELECT \"r0_0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) COLUMNS (n.title AS \"r0_0\")))"
        'findByDirectorsNameAndRolesIsEmpty'       | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (a0.name = ?) COLUMNS (n.title AS \"f0\"))) AND \"n__ID_\" NOT IN (SELECT \"r1_0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[ar0 IS ACTED_IN]- (a0 IS Person) COLUMNS (n.title AS \"r1_0\")))"
        'countByDirectorsIsEmpty'                  | 0     | "SELECT COUNT(DISTINCT \"c0\") AS \"result\" FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS (n.title AS \"c0\")) WHERE \"c0\" NOT IN (SELECT \"r0_0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) COLUMNS (n.title AS \"r0_0\")))"
        'findByReleasedOrderByDirectorsBorn'       | 1     | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) WHERE (n.released = ?) COLUMNS ($COLUMNS)) ORDER BY (SELECT MIN(\"o0_0\") FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) COLUMNS (a0.born AS \"o0_0\", n.title AS \"o0_1\")) WHERE \"o0_1\" = \"n__ID_\") ASC"
        'findByDirectorsNameOrderByDirectorsBornDesc' | 1  | "SELECT * FROM GRAPH_TABLE (movies MATCH (n IS Movie) COLUMNS ($COLUMNS)) WHERE \"n__ID_\" IN (SELECT \"f0\" FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) WHERE (a0.name = ?) COLUMNS (n.title AS \"f0\"))) ORDER BY (SELECT MAX(\"o0_0\") FROM GRAPH_TABLE (movies MATCH (n IS Movie), (n) <-[IS DIRECTED]- (a0 IS Person) COLUMNS (a0.born AS \"o0_0\", n.title AS \"o0_1\")) WHERE \"o0_1\" = \"n__ID_\") DESC"
    }

    void "test SQL/PGQ tests the absence of a to-one relationship"() {
        when:
        def repository = buildRepository('test.MentorRepository', """
$MOVIES

@TestOracleRepository
@PropertyGraph("people")
interface MentorRepository extends GenericRepository<Person, String> {
    List<Person> findByMentorIsNull();
}
""")

        then:
        getQuery(findMethod(repository, 'findByMentorIsNull')) == "SELECT * FROM GRAPH_TABLE (people MATCH (n IS Person) COLUMNS ($PERSON_COLUMNS)) WHERE \"n__ID_\" NOT IN (SELECT \"r0_0\" FROM GRAPH_TABLE (people MATCH (n IS Person), (n) -[IS FOLLOWS]-> (a0 IS Person) COLUMNS (n.id AS \"r0_0\")))"
    }

    @Unroll
    void "a non-blocking repository rejects a method returning #description"() {
        when:
        buildRepository('test.BlockingRepository', """
$MOVIES

@TestNonBlockingRepository(graph = "movies")
interface BlockingRepository extends $parent {
    $method
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains("so the method [$name] must return a reactive or asynchronous type")

        where:
        description     | parent                               | method                                  | name
        'a list'        | 'GenericRepository<Movie, String>'   | 'List<Movie> findByReleased(int year);' | 'findByReleased'
        'an entity'     | 'GenericRepository<Movie, String>'   | 'Movie findById(String id);'            | 'findById'
        'a number'      | 'GenericRepository<Movie, String>'   | 'long countByReleased(int year);'       | 'countByReleased'
        'an optional'   | 'GenericRepository<Movie, String>'   | 'Optional<Movie> find(String title);'   | 'find'
        'nothing'       | 'GenericRepository<Movie, String>'   | 'void deleteById(String id);'           | 'deleteById'
        'an entity too' | 'CrudRepository<Movie, String>'      | ''                                      | 'findById'
    }

    void "a non-blocking repository accepts reactive and asynchronous methods"() {
        when:
        def definition = buildRepository('test.ReactiveRepository', """
$MOVIES

interface Counts<R> {
    R countByReleasedLessThan(int year);
}

@TestNonBlockingRepository(graph = "movies")
interface ReactiveRepository extends io.micronaut.data.repository.reactive.ReactorCrudRepository<Movie, String>, Counts<java.util.concurrent.CompletableFuture<Long>> {
    reactor.core.publisher.Flux<Movie> findByReleased(int year);
    org.reactivestreams.Publisher<Movie> findByTitle(String title);
    java.util.concurrent.CompletableFuture<Long> countByReleased(int year);
    default String name() {
        return "movies";
    }
}
""")

        then:
        definition != null
    }

    void "test two relationships sharing an edge table fail the build"() {
        when:
        buildRepository('test.FollowerRepository', """
@Node
class Account {
    @Id
    private String handle;
    @Relationship(type = "SUBSCRIBES")
    private List<Channel> subscriptions = new ArrayList<>();
    @Relationship(type = "SUBSCRIBES", direction = Direction.INCOMING)
    private List<Channel> subscribers = new ArrayList<>();

    public String getHandle() { return handle; }
    public void setHandle(String handle) { this.handle = handle; }
    public List<Channel> getSubscriptions() { return subscriptions; }
    public void setSubscriptions(List<Channel> subscriptions) { this.subscriptions = subscriptions; }
    public List<Channel> getSubscribers() { return subscribers; }
    public void setSubscribers(List<Channel> subscribers) { this.subscribers = subscribers; }
}

@Node
class Channel {
    @Id
    private String name;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

@TestOracleRepository
@PropertyGraph("accounts")
interface FollowerRepository extends GenericRepository<Account, String> {
    List<Account> findByHandle(String handle);
}
""")

        then:
        def e = thrown(RuntimeException)
        e.message.contains('Relationships [test.Account.subscriptions] and [test.Account.subscribers] both map to the edge table "ACCOUNT_SUBSCRIBES", which can only hold one relationship type between one pair of nodes: use a relationship entity for each of them')
    }

    static final String FILMS = '''
@Node
class Film {
    @Id
    private String title;
    @Relationship(type = "STARRED_IN", direction = Direction.INCOMING)
    private List<Credit> credits = new ArrayList<>();

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public List<Credit> getCredits() { return credits; }
    public void setCredits(List<Credit> credits) { this.credits = credits; }
}

@RelationshipProperties
class Credit {
    @RelationshipId
    private String id;
    private String role;
    @TargetNode
    private Star star;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public Star getStar() { return star; }
    public void setStar(Star star) { this.star = star; }
}
'''

    void "test a relationship entity on both sides of a relationship fails the build"() {
        when:
        buildRepository('test.FilmRepository', """
$FILMS

@RelationshipProperties
class Appearance {
    @RelationshipId
    private String id;
    @TargetNode
    private Film film;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Film getFilm() { return film; }
    public void setFilm(Film film) { this.film = film; }
}

@Node
class Star {
    @Id
    private String name;
    @Relationship(type = "STARRED_IN")
    private List<Appearance> appearances = new ArrayList<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Appearance> getAppearances() { return appearances; }
    public void setAppearances(List<Appearance> appearances) { this.appearances = appearances; }
}

@TestOracleRepository
@PropertyGraph("films")
interface FilmRepository extends GenericRepository<Film, String> {
    List<Film> findByTitle(String title);
}
""")

        then: "the conflict is found on a node reached through a relationship entity"
        def e = thrown(RuntimeException)
        e.message.contains('Relationships [test.Star.appearances] and [test.Film.credits] are the two sides of one relationship with the edge tables "APPEARANCE" and "CREDIT": declare the relationship entity on one side only')
    }

    void "test a relationship entity on one side of a relationship compiles"() {
        when:
        def repository = buildRepository('test.FilmRepository', """
$FILMS

@Node
class Star {
    @Id
    private String name;
    @Relationship(type = "STARRED_IN")
    private List<Film> films = new ArrayList<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Film> getFilms() { return films; }
    public void setFilms(List<Film> films) { this.films = films; }
}

@TestOracleRepository
@PropertyGraph("films")
interface FilmRepository extends GenericRepository<Film, String> {
    List<Film> findByCreditsStarName(String name);
}
""")

        then:
        getQuery(findMethod(repository, 'findByCreditsStarName')).contains('STARRED_IN')
    }

    private static ExecutableMethod<?, ?> findMethod(BeanDefinition<?> definition, String name) {
        def method = definition.executableMethods.find { it.methodName == name }
        assert method != null: "No method $name"
        return method
    }

    private static ExecutableMethod<?, ?> findMethod(BeanDefinition<?> definition, String name, int arity) {
        def method = definition.executableMethods.find { it.methodName == name && it.argumentTypes.length == arity }
        assert method != null: "No method $name with $arity arguments"
        return method
    }
}
