package io.micronaut.data.age.r2dbc.features;

import io.micronaut.context.annotation.Requires;
import io.micronaut.data.age.r2dbc.annotation.AgeR2dbcRepository;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;

@Requires(property = "spec.name", value = "AgeR2dbcDataSourceGraphsSpec")
@AgeR2dbcRepository("reportingDb")
public interface ReportingAccountRepository extends ReactorCrudRepository<Account, Long> {
}
