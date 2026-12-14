package io.micronaut.data.age.r2dbc.features;

import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Node;

@Node
public class Account {
    @Id
    @GeneratedValue
    private Long id;
    private final String email;
    private final String handle;

    public Account(String email, String handle) {
        this.email = email;
        this.handle = handle;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getEmail() {
        return email;
    }

    public String getHandle() {
        return handle;
    }
}
