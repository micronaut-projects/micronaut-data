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
package io.micronaut.data.r2dbc.postgres;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.r2dbc.annotation.R2dbcRepository;
import io.micronaut.data.repository.GenericRepository;
import io.micronaut.data.tck.entities.AssignedIdReturningEntity;

import reactor.core.publisher.Flux;

import java.util.List;
import java.util.concurrent.CompletionStage;

@R2dbcRepository(dialect = Dialect.POSTGRES)
public interface PostgresAsyncAssignedIdReturningRepository extends GenericRepository<AssignedIdReturningEntity, Long> {

    CompletionStage<List<AssignedIdReturningEntity>> insertReturning(Iterable<AssignedIdReturningEntity> entities);

    CompletionStage<AssignedIdReturningEntity> updateReturning(AssignedIdReturningEntity entity);

    CompletionStage<AssignedIdReturningEntity> deleteReturning(AssignedIdReturningEntity entity);

    CompletionStage<List<AssignedIdReturningEntity>> deleteReturning(Iterable<AssignedIdReturningEntity> entities);

    @Query("UPDATE \"assigned_id_returning_entity\" SET \"title\" = 'renamed' WHERE \"title\" = :title RETURNING *")
    CompletionStage<List<AssignedIdReturningEntity>> renameReturning(AssignedIdReturningEntity entity);

    @Query("DELETE FROM \"assigned_id_returning_entity\" WHERE \"title\" = :title RETURNING *")
    CompletionStage<List<AssignedIdReturningEntity>> removeReturning(AssignedIdReturningEntity entity);

    @Query("UPDATE \"assigned_id_returning_entity\" SET \"title\" = 'reactive' WHERE \"title\" = :title RETURNING *")
    Flux<AssignedIdReturningEntity> renameReactive(AssignedIdReturningEntity entity);
}
