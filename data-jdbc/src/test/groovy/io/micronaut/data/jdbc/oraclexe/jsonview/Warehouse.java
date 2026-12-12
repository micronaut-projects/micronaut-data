package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Relation;

import java.util.List;

/**
 * An entity with a composite id and a many-to-many join table.
 */
@MappedEntity(value = "TBL_WAREHOUSE", alias = "wh")
public record Warehouse(
    @EmbeddedId
    WarehouseId id,
    String name,
    @Nullable
    @Relation(Relation.Kind.MANY_TO_MANY)
    List<Supplier> suppliers
) {
}
