package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.MappedEntity;

/**
 * An entity with a composite id of two associations.
 */
@MappedEntity(value = "TBL_SUPPLY", alias = "sp")
public record Supply(
    @EmbeddedId
    SupplyId id,
    Integer quantity
) {
}
