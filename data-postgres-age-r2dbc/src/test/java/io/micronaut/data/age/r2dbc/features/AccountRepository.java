package io.micronaut.data.age.r2dbc.features;

import io.micronaut.data.age.r2dbc.annotation.AgeR2dbcRepository;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;

@AgeR2dbcRepository
public interface AccountRepository extends ReactorCrudRepository<Account, Long> {
}
