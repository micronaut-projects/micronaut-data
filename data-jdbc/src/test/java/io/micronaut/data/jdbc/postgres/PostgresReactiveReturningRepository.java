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
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface PostgresReactiveReturningRepository extends GenericRepository<AssignedIdReturningEntity, Long> {

    Mono<AssignedIdReturningEntity> insertReturning(AssignedIdReturningEntity entity);

    Flux<AssignedIdReturningEntity> insertReturning(Iterable<AssignedIdReturningEntity> entities);

    Mono<AssignedIdReturningEntity> updateReturning(AssignedIdReturningEntity entity);

    Flux<AssignedIdReturningEntity> updateReturning(Iterable<AssignedIdReturningEntity> entities);

    @Query("UPDATE \"assigned_id_returning_entity\" SET \"title\" = :title WHERE \"id\" = :id RETURNING NULLIF(\"title\", 'none')")
    Mono<String> updateReturningTitleOrNull(Long id, String title);

    Mono<AssignedIdReturningEntity> deleteReturning(AssignedIdReturningEntity entity);

    Flux<AssignedIdReturningEntity> deleteReturning(Iterable<AssignedIdReturningEntity> entities);

    @Query("DELETE FROM \"assigned_id_returning_entity\" WHERE \"title\" = :title RETURNING *")
    Flux<AssignedIdReturningEntity> removeReturning(AssignedIdReturningEntity entity);

    @Query("DELETE FROM \"assigned_id_returning_entity\" WHERE \"id\" = :id RETURNING *")
    Flux<AssignedIdReturningEntity> removeReturning(Iterable<AssignedIdReturningEntity> entities);

    @Procedure("add1")
    Mono<Integer> add1(int input);
}
