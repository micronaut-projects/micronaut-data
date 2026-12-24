import { Direction, PathDirection, PathLimit } from "java:io.micronaut.data.graph.annotation";
import { GraphPath, GraphRelationship } from "java:io.micronaut.data.graph.model";
import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { UUID } from "java:java.util";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Person } from "./Person";

export interface PersonRepository extends CrudRepository<Person, UUID> {
}

@Neo4jRepository
export abstract class PersonRepository {
    abstract findByName(name: string): Promise<Person | null>;

    abstract findByKnowsName(name: string): Promise<Person[]>;

    // tag::paths[]
    abstract findShortestPath(from: Person, to: Person): Promise<GraphPath<Person> | null>; // <1>

    findShortestPathByFollows(from: UUID, to: UUID, @PathLimit maxDepth: int): Promise<GraphPath<Person> | null> { // <2>
        return provided();
    }

    @PathLimit(4)
    findAllPathsByFollows(from: Person, to: Person): Promise<GraphPath<Person>[]> { // <3>
        return provided();
    }

    abstract existsPathByFollows(from: Person, to: Person): Promise<boolean>; // <4>
    // end::paths[]

    // tag::pathOptions[]
    findShortestPathByFollowsBetweenName(from: string, to: string, @PathLimit maxDepth: int): Promise<GraphPath<Person> | null> { // <1>
        return provided();
    }

    @PathLimit(4)
    @PathDirection(Direction.UNDIRECTED) // <2>
    existsPathByFollowsBetweenName(from: string, to: string): Promise<boolean> {
        return provided();
    }
    // end::pathOptions[]

    // tag::pathDirection[]
    @PathLimit(4)
    hasPathByFollows(from: Person, to: Person, @PathDirection direction: Direction): Promise<boolean> { // <1>
        return provided();
    }
    // end::pathDirection[]

    // tag::relationships[]
    abstract findRelationships(from: Person, to: Person): Promise<GraphRelationship<Person, Person>[]>;

    abstract countRelationshipsByFollows(): Promise<long>;
    // end::relationships[]
}
