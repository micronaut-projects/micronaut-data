import { GraphCriteria } from "java:io.micronaut.data.graph.model.criteria";
import { PredicateSpecification } from "java:io.micronaut.data.repository.jpa.criteria";
import type { int } from "micronaut";
import { Movie } from "./Movie";

// tag::specifications[]
export function releasedAfter(year: int): PredicateSpecification<Movie> { // <1>
    return PredicateSpecification.where<Movie>((root, criteriaBuilder) => criteriaBuilder.greaterThan(root.get<int>("released"), year));
}

export function directedBy(name: string): PredicateSpecification<Movie> { // <2>
    return PredicateSpecification.where<Movie>((root, criteriaBuilder) => criteriaBuilder.equal(root.join("directors").get("name"), name));
}
// end::specifications[]

// tag::graphCriteria[]
export function withRoles(): PredicateSpecification<Movie> { // <1>
    return PredicateSpecification.where<Movie>(root => GraphCriteria.related(root, "roles"));
}

export function connectedTo(title: string, hops: int): PredicateSpecification<Movie> { // <2>
    return PredicateSpecification.where<Movie>((root, criteriaBuilder) =>
        GraphCriteria.connected(root, Movie, criteriaBuilder.literal(title), hops));
}
// end::graphCriteria[]
