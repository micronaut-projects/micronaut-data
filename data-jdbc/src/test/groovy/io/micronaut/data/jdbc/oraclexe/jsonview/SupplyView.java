package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.JsonView;

/**
 * A view over an entity with a composite id of two associations whose target ids have the same name.
 */
@JsonView(entity = Supply.class, alias = "spv")
public record SupplyView(
    @EmbeddedId
    SupplyId id,
    Integer quantity
) {
}
