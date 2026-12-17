package io.micronaut.data.graph.runtime.entities;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.TenantId;
import io.micronaut.data.graph.annotation.Node;

/**
 * A node with a tenant property, which the graph processor rejects. The tests are compiled without it, as are the
 * entities of a module that does not run it.
 */
@Node
public class TenantNode {
    @Id
    private String name;

    @TenantId
    private String tenant;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getTenant() {
        return tenant;
    }

    public void setTenant(String tenant) {
        this.tenant = tenant;
    }
}
