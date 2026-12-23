import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { AsyncJpaSpecificationExecutor } from "java:io.micronaut.data.repository.jpa.async";
import { PredicateSpecification } from "java:io.micronaut.data.repository.jpa.criteria";
import { CriteriaBuilder, CriteriaUpdate, Predicate, Root } from "java:jakarta.persistence.criteria";
import type { int, long } from "micronaut";
import { Person } from "./Person";

// tag::repository[]
type PersonQueries = AsyncJpaSpecificationExecutor<Person> & CrudRepository<Person, long>;

export interface PersonRepository extends PersonQueries {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class PersonRepository {
}
// end::repository[]

// tag::specifications[]
// tag::allSpecifications[]
export function nameEquals(name: string): PredicateSpecification<Person> {
    return PredicateSpecification.where<Person>((root, criteriaBuilder) => criteriaBuilder.equal(root.get("name"), name));
}

export function longNameEquals(longName: string): PredicateSpecification<Person> {
    return PredicateSpecification.where<Person>((root, criteriaBuilder) => criteriaBuilder.equal(root.get("longName"), longName));
}

export function ageIsLessThan(age: int): PredicateSpecification<Person> {
    return PredicateSpecification.where<Person>((root, criteriaBuilder) => criteriaBuilder.lessThan(root.get("age"), age));
}
// end::specifications[]

export function setNewName(newName: string, where: PredicateSpecification<Person>) {
    return (root: Root<Person>, query: CriteriaUpdate<Person>, criteriaBuilder: CriteriaBuilder): Predicate | null => {
        // tag::setUpdate[]
        query.set(root.get("name"), newName);
        // end::setUpdate[]
        return where.toPredicate(root, criteriaBuilder);
    };
}
// end::allSpecifications[]
