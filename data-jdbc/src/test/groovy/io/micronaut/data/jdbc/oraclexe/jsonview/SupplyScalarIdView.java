package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.JsonView;

/**
 * A view exposing the association ids of the composite id of {@link Supply} as scalar fields.
 */
@JsonView(entity = Supply.class, alias = "ssv")
public record SupplyScalarIdView(
    @EmbeddedId
    SupplyScalarId id,
    Integer quantity
) {
}
