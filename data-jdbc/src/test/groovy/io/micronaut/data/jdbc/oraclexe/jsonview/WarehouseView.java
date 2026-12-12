package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.JsonView;

/**
 * A view over an entity with a composite id and a many-to-many join table.
 */
@JsonView(entity = Warehouse.class, alias = "whv")
public record WarehouseView(
    @EmbeddedId
    WarehouseId id,
    String name
) {
}
