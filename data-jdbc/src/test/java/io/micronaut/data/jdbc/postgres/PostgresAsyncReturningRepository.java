/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.jdbc.postgres;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.sql.Procedure;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.GenericRepository;
import io.micronaut.data.tck.entities.AssignedIdReturningEntity;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface PostgresAsyncReturningRepository extends GenericRepository<AssignedIdReturningEntity, Long> {

    CompletableFuture<AssignedIdReturningEntity> insertReturning(AssignedIdReturningEntity entity);

    CompletionStage<List<AssignedIdReturningEntity>> insertReturning(Iterable<AssignedIdReturningEntity> entities);

    CompletionStage<AssignedIdReturningEntity> updateReturning(AssignedIdReturningEntity entity);

    CompletableFuture<List<AssignedIdReturningEntity>> updateReturning(Iterable<AssignedIdReturningEntity> entities);

    CompletableFuture<String> updateByIdReturningTitle(Long id, String title);

    CompletionStage<AssignedIdReturningEntity> deleteReturning(AssignedIdReturningEntity entity);

    CompletionStage<List<AssignedIdReturningEntity>> deleteReturning(Iterable<AssignedIdReturningEntity> entities);

    @Query("DELETE FROM \"assigned_id_returning_entity\" WHERE \"title\" = :title RETURNING *")
    CompletionStage<List<AssignedIdReturningEntity>> removeReturning(AssignedIdReturningEntity entity);

    @Query("DELETE FROM \"assigned_id_returning_entity\" WHERE \"id\" = :id RETURNING *")
    CompletionStage<List<AssignedIdReturningEntity>> removeReturning(Iterable<AssignedIdReturningEntity> entities);

    @Procedure("add1")
    CompletionStage<Integer> add1(int input);
}
