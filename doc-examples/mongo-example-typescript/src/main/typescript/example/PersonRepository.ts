import { PersistentEntityCriteriaBuilder } from "java:io.micronaut.data.model.jpa.criteria";
import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { AsyncJpaSpecificationExecutor } from "java:io.micronaut.data.repository.jpa.async";
import { PredicateSpecification } from "java:io.micronaut.data.repository.jpa.criteria";
import { ObjectId } from "java:org.bson.types";
import { Person } from "./Person";

// tag::repository[]
type PersonQueries = AsyncJpaSpecificationExecutor<Person> & CrudRepository<Person, ObjectId>;

export interface PersonRepository extends PersonQueries {
}

@MongoRepository
export abstract class PersonRepository {
// end::repository[]
    // tag::method_collection_contains[]
    abstract findByInterestsCollectionContains(interest: string): Promise<Person[]>;
    // end::method_collection_contains[]
// tag::repository[]
}
// end::repository[]

export function nameEquals(name: string): PredicateSpecification<Person> {
    return PredicateSpecification.where<Person>((root, criteriaBuilder) => criteriaBuilder.equal(root.get("name"), name));
}

// tag::spec_array_contains[]
export function interestsContains(interest: string): PredicateSpecification<Person> {
    return PredicateSpecification.where<Person>((root, criteriaBuilder) =>
        (criteriaBuilder as PersistentEntityCriteriaBuilder).arrayContains(root.get("interests"), criteriaBuilder.literal(interest)));
}
// end::spec_array_contains[]
