package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.Relation;
import jakarta.persistence.Embeddable;

/**
 * A composite id of two associations whose target ids have the same name {@code id}.
 */
@Embeddable
public record SupplyId(
    @Relation(Relation.Kind.MANY_TO_ONE)
    Supplier supplier,
    @Relation(Relation.Kind.MANY_TO_ONE)
    Product product
) {
}
