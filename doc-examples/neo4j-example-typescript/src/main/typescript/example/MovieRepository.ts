import { Join, Query } from "java:io.micronaut.data.annotation";
import { PathLimit } from "java:io.micronaut.data.graph.annotation";
import { GraphPath, GraphRelationship } from "java:io.micronaut.data.graph.model";
import { Page, Pageable } from "java:io.micronaut.data.model";
import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { UUID } from "java:java.util";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Movie } from "./Movie";
import { MovieSummary } from "./MovieSummary";
import { Person } from "./Person";
import { Role } from "./Role";

// tag::repository[]
export interface MovieRepository extends CrudRepository<Movie, string> { // <2>
}

@Neo4jRepository // <1>
export abstract class MovieRepository {
// end::repository[]

    // tag::finders[]
    abstract findByReleasedGreaterThanOrderByReleased(year: int): Promise<Movie[]>;

    abstract findByTitleContainsIgnoreCase(text: string): Promise<Movie[]>;

    abstract countByReleasedLessThan(year: int): Promise<long>;

    abstract findByReleasedGreaterThan(year: int, pageable: Pageable): Promise<Page<Movie>>;
    // end::finders[]

    // tag::traversal[]
    abstract findByDirectorsName(name: string): Promise<Movie[]>; // <1>

    abstract findByRolesPersonName(name: string): Promise<Movie[]>; // <2>
    // end::traversal[]

    // tag::join[]
    @Join("roles") // <1>
    @Join("directors")
    findByTitle(title: string): Promise<Movie | null> {
        return provided();
    }
    // end::join[]

    // tag::nestedJoin[]
    @Join("directors")
    @Join("directors.follows") // <1>
    findByReleased(year: int): Promise<Movie[]> {
        return provided();
    }
    // end::nestedJoin[]

    // tag::projection[]
    abstract findTitleByReleasedGreaterThanOrderByTitle(year: int): Promise<string[]>;

    abstract findByReleasedBetween(from: int, to: int): Promise<MovieSummary[]>;
    // end::projection[]

    // tag::crossType[]
    abstract findRelationshipsByDirectors(title: string, director: UUID): Promise<GraphRelationship<Person, Movie>[]>; // <1>

    @PathLimit(3)
    findAllPathsToPerson(title: string, person: UUID): Promise<GraphPath<any>[]> { // <2>
        return provided();
    }

    @PathLimit(4)
    findShortestPathToPersonBetweenTitleAndName(title: string, name: string): Promise<GraphPath<any> | null> { // <3>
        return provided();
    }
    // end::crossType[]

    // tag::relationshipEntities[]
    abstract findRelationshipsByRoles(title: string, person: UUID): Promise<Role[]>; // <1>
    // end::relationshipEntities[]

    // tag::query[]
    @Query("MATCH (m:Movie)<-[:ACTED_IN]-(p:Person) WHERE p.name = $name RETURN m ORDER BY m.released")
    findMoviesActedInBy(name: string): Promise<Movie[]> {
        return provided();
    }

    @Query("MATCH (m:Movie {title: $title}) SET m.votes = coalesce(m.votes, 0) + 1")
    vote(title: string): Promise<void> {
        return provided();
    }
    // end::query[]
// tag::repository[]
}
// end::repository[]
