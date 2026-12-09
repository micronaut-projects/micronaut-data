package io.micronaut.data.oracle.graph.r2dbc

import io.micronaut.context.annotation.Property
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.graph.tck.AbstractReactiveGraphRepositorySpec
import io.micronaut.data.graph.tck.entities.Movie
import io.micronaut.data.graph.tck.entities.Person
import io.micronaut.data.graph.tck.entities.Role
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.transaction.TransactionDefinition
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Inject
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@MicronautTest(transactional = false)
@Property(name = "r2dbc.datasources.default.schema-generate", value = "CREATE_DROP")
@Property(name = "r2dbc.datasources.default.packages", value = "io.micronaut.data.graph.tck.entities")
class OracleGraphR2dbcGraphRepositorySpec extends AbstractReactiveGraphRepositorySpec {

    @Inject
    ConnectionFactory connectionFactory

    private final Set<String> savedPeople = new LinkedHashSet<>()
    private final AtomicLong nextRoleId = new AtomicLong(1L)

    @Override
    boolean supportsRelationshipWrites() {
        return false
    }

    @Override
    boolean supportsRelationshipReads() {
        return false
    }

    @Override
    boolean supportsPaths() {
        return false
    }

    @Override
    boolean supportsConnectedCriteria() {
        return false
    }

    /**
     * Oracle fails a read-only transaction with ORA-01466 while the tables it reads are newer than the snapshot it can
     * take, which happens shortly after the schema of the spec is created.
     */
    @Override
    protected void awaitReadOnlySnapshot() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (true) {
            try {
                transactionOperations.withTransactionMono(TransactionDefinition.READ_ONLY) { status ->
                    Mono.from(movieRepository.count())
                }.block()
                return
            } catch (DataAccessException e) {
                if (!String.valueOf(e.message).contains('ORA-01466') || System.nanoTime() > deadline) {
                    throw e
                }
                Thread.sleep(500)
            }
        }
    }

    @Override
    protected Movie saveMovie(Movie movie) {
        List<Person> directors = movie.directors ?: []
        List<Role> roles = movie.roles ?: []
        movie.directors = []
        movie.roles = []
        Movie saved
        try {
            saved = movieRepository.save(movie).block()
        } finally {
            movie.directors = directors
            movie.roles = roles
        }
        directors.each { Person director ->
            savePersonOnce(director)
            sql('INSERT INTO "MOVIE_DIRECTED" ("MOVIEID", "DIRECTORSID") SELECT ' + literal(saved.title) + ', "ID" FROM "PERSON" WHERE "NAME" = ' + literal(director.name))
        }
        roles.each { Role role ->
            savePersonOnce(role.person)
            String rolesJson = '[' + (role.roles ?: []).collect { '"' + it.replace('"', '\\"') + '"' }.join(',') + ']'
            sql('INSERT INTO "ROLE" ("ID", "ROLES", "PERSONID", "MOVIEID") SELECT ' + nextRoleId.getAndIncrement() + ', ' + literal(rolesJson) + ', "ID", ' + literal(saved.title) + ' FROM "PERSON" WHERE "NAME" = ' + literal(role.person.name))
        }
        return saved
    }

    @Override
    protected Person savePerson(Person person) {
        Person mentor = person.mentor
        person.mentor = null
        Person saved
        try {
            saved = savePersonOnce(person)
        } finally {
            person.mentor = mentor
        }
        if (mentor != null) {
            savePerson(mentor)
            sql('INSERT INTO "PERSON_MENTORED_BY" ("PERSONID", "MENTORID") SELECT a."ID", b."ID" FROM "PERSON" a, "PERSON" b WHERE a."NAME" = ' + literal(saved.name) + ' AND b."NAME" = ' + literal(mentor.name))
        }
        return saved
    }

    private Person savePersonOnce(Person person) {
        if (savedPeople.add(person.name)) {
            Person mentor = person.mentor
            List<Person> acquaintances = person.acquaintances
            List<Person> endorsers = person.endorsers
            person.mentor = null
            person.acquaintances = []
            person.endorsers = []
            try {
                return personRepository.save(person).block()
            } finally {
                person.mentor = mentor
                person.acquaintances = acquaintances
                person.endorsers = endorsers
            }
        }
        return personRepository.findByName(person.name).block()
    }

    @Override
    protected void clearGraph() {
        savedPeople.clear()
        sql('DELETE FROM "ROLE"', 'DELETE FROM "MOVIE_DIRECTED"', 'DELETE FROM "PERSON_MENTORED_BY"')
        super.clearGraph()
    }

    private void sql(String... statements) {
        Flux.usingWhen(
            connectionFactory.create(),
            (Connection connection) -> Flux.fromArray(statements).concatMap { String statement ->
                Flux.from(connection.createStatement(statement).execute()).concatMap { result -> result.rowsUpdated }
            },
            (Connection connection) -> connection.close()
        ).blockLast()
    }

    private static String literal(String value) {
        "'" + value.replace("'", "''") + "'"
    }
}
