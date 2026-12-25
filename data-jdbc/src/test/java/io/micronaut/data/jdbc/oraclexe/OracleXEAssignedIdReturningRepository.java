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
package io.micronaut.data.jdbc.oraclexe;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;
import io.micronaut.data.tck.entities.AssignedIdReturningEntity;

import java.util.List;

@JdbcRepository(dialect = Dialect.ORACLE)
public interface OracleXEAssignedIdReturningRepository extends CrudRepository<AssignedIdReturningEntity, Long> {

    AssignedIdReturningEntity insertReturning(AssignedIdReturningEntity entity);

    List<AssignedIdReturningEntity> insertReturning(Iterable<AssignedIdReturningEntity> entities);

    AssignedIdReturningEntity updateReturning(AssignedIdReturningEntity entity);

    List<AssignedIdReturningEntity> updateReturning(Iterable<AssignedIdReturningEntity> entities);

    AssignedIdReturningEntity deleteReturning(AssignedIdReturningEntity entity);

    List<AssignedIdReturningEntity> deleteReturning(Iterable<AssignedIdReturningEntity> entities);

    /**
     * A block with a second statement, so that the rows are not counted.
     */
    @Query("BEGIN UPDATE \"ASSIGNED_ID_RETURNING_ENTITY\" SET \"TITLE\" = :title WHERE \"ID\" = :id RETURNING \"ID\",\"TITLE\" INTO ?,?; NULL; END;")
    AssignedIdReturningEntity updateReturningWithBlock(AssignedIdReturningEntity entity);

    @Query("BEGIN DELETE FROM \"ASSIGNED_ID_RETURNING_ENTITY\" WHERE \"ID\" = :id RETURNING \"ID\",\"TITLE\" INTO ?,?; NULL; END;")
    AssignedIdReturningEntity deleteReturningWithBlock(Long id);

    @Query("UPDATE \"ASSIGNED_ID_RETURNING_ENTITY\" SET \"TITLE\" = '/*;' WHERE \"ID\" = :id RETURNING \"TITLE\" INTO ?")
    String updateReturningTitleWithSemicolon(Long id);
}
