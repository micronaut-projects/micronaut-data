package io.micronaut.data.search.elasticsearch;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.TenantId;

/**
 * An entity with a tenant id and no repository, which the document search operations must refuse at runtime.
 */
@MappedEntity("tenant_note")
public class TenantNote {

    @Id
    private String id;

    @TenantId
    private String tenancy;

    public TenantNote(String id, String tenancy) {
        this.id = id;
        this.tenancy = tenancy;
    }

    public String getId() {
        return id;
    }

    public String getTenancy() {
        return tenancy;
    }
}
