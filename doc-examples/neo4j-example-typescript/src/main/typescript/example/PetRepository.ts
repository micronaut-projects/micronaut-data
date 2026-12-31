import { Query } from "java:io.micronaut.data.annotation";
import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import { Pet } from "./Pet";

export interface PetRepository extends CrudRepository<Pet, string> {
}

@Neo4jRepository
export abstract class PetRepository {
    // tag::query[]
    @Query("MATCH (p:Pet) WHERE p.goesInPatch = $goesInPatch RETURN p")
    findByGoesInPatch(goesInPatch: boolean): Promise<Pet[]> {
        return provided();
    }
    // end::query[]
}
