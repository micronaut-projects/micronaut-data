import { PartitionKey } from "java:com.azure.cosmos.models";
import { Id, Join, Query } from "java:io.micronaut.data.annotation";
import { CosmosRepository } from "java:io.micronaut.data.cosmos.annotation";
import { PersistentEntityCriteriaBuilder } from "java:io.micronaut.data.model.jpa.criteria";
import { PageableRepository } from "java:io.micronaut.data.repository";
import { AsyncJpaSpecificationExecutor } from "java:io.micronaut.data.repository.jpa.async";
import { PredicateSpecification } from "java:io.micronaut.data.repository.jpa.criteria";
import { Date, Map } from "java:java.util";
import { provided } from "micronaut";
import type { JavaOptional } from "micronaut";
import { Child } from "./Child";
import { Family } from "./Family";
import { GenderAware } from "./GenderAware";
import { PetType } from "./Pet";

type FamilyQueries = AsyncJpaSpecificationExecutor<Family> & PageableRepository<Family, string>;

export interface FamilyRepository extends FamilyQueries {
}

@CosmosRepository
export abstract class FamilyRepository {
    // tag::partitionkey[]
    abstract queryById(id: string, partitionKey: PartitionKey): Promise<JavaOptional<Family>>;

    updateRegistered(@Id id: string, registered: boolean, partitionKey: PartitionKey): Promise<void> {
        return provided();
    }

    abstract deleteByLastName(lastName: string, partitionKey: PartitionKey): Promise<void>;

    abstract removeById(id: string, partitionKey: PartitionKey): Promise<void>;
    // end::partitionkey[]

    // tag::relations[]
    abstract findByAddressStateAndAddressCityOrderByAddressCity(state: string, city: string): Promise<Family[]>;

    abstract updateByAddressCounty(county: string, registered: boolean, registeredDate: Date | null): Promise<void>;

    @Join({ value: "children.pets", alias: "pets" })
    findByChildrenPetsType(type: PetType): Promise<Family[]> {
        return provided();
    }

    abstract findChildrenByChildrenPetsGivenName(name: string): Promise<Child[]>;
    // end::relations[]

    // tag::method_array_contains[]
    abstract findByTagsArrayContains(tag: string): Promise<Family[]>;
    // end::method_array_contains[]

    // tag::array_contains_partial[]
    @Query("SELECT DISTINCT VALUE f FROM family f WHERE ARRAY_CONTAINS(f.children, :gender, true)")
    childrenArrayContainsGender(gender: Map.Entry<string, any>): Promise<Family[]> {
        return provided();
    }
    // end::array_contains_partial[]
}

// tag::predicate_array_contains[]
export function tagsContain(tag: string): PredicateSpecification<Family> {
    return PredicateSpecification.where<Family>((root, criteriaBuilder) =>
        (criteriaBuilder as PersistentEntityCriteriaBuilder).arrayContains(root.get("tags"), criteriaBuilder.literal(tag)));
}
// end::predicate_array_contains[]

// tag::predicate_array_contains_partial[]
export function childrenContainGender(gender: GenderAware): PredicateSpecification<Family> {
    return PredicateSpecification.where<Family>((root, criteriaBuilder) =>
        (criteriaBuilder as PersistentEntityCriteriaBuilder).arrayContains(root.join("children"), criteriaBuilder.literal(gender)));
}
// end::predicate_array_contains_partial[]
