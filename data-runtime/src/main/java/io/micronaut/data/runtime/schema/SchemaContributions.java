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
package io.micronaut.data.runtime.schema;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.runtime.config.SchemaGenerate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The contributions of the {@link SchemaContributor} beans to the schema generation of one data source.
 *
 * @param tableEntities          The entities whose tables the schema generator generates
 * @param dropStatements             The drop statements, run with {@code CREATE_DROP} before the tables are dropped
 * @param beforeTablesDropStatements The drop statements run with {@code CREATE_DROP} after the tables are dropped
 * @param beforeTablesStatements     The statements run before the tables are created
 * @param createStatements           The statements run after the tables are created
 * @param entityContributors         The class name of the contributor that selected each entity, by entity name
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public record SchemaContributions(PersistentEntity[] tableEntities,
                                  List<String> dropStatements,
                                  List<String> beforeTablesDropStatements,
                                  List<String> beforeTablesStatements,
                                  List<String> createStatements,
                                  Map<String, String> entityContributors) {

    /**
     * @param tableEntities The entities whose tables the schema generator builds
     * @param dropStatements The contributed drop statements
     * @param beforeTablesDropStatements The contributed drop statements of the objects the tables depend on
     * @param beforeTablesStatements The contributed statements run before the tables are created
     * @param createStatements The contributed statements run after the tables are created
     */
    public SchemaContributions(PersistentEntity[] tableEntities,
                               List<String> dropStatements,
                               List<String> beforeTablesDropStatements,
                               List<String> beforeTablesStatements,
                               List<String> createStatements) {
        this(tableEntities, dropStatements, beforeTablesDropStatements, beforeTablesStatements, createStatements, Map.of());
    }

    /**
     * Collects the contributions for a data source.
     *
     * @param contributors The contributors, in order
     * @param context      The schema generation of the data source, with all its entities
     * @return The contributions
     */
    public static SchemaContributions of(Collection<? extends SchemaContributor> contributors, SchemaContext context) {
        List<PersistentEntity> remaining = new ArrayList<>(context.entities());
        List<String> drop = new ArrayList<>();
        List<String> beforeTablesDrop = new ArrayList<>();
        List<String> beforeTables = new ArrayList<>();
        List<String> create = new ArrayList<>();
        Map<String, String> entityContributors = new LinkedHashMap<>();
        boolean generates = context.schemaGenerate() == SchemaGenerate.CREATE || context.schemaGenerate() == SchemaGenerate.CREATE_DROP;
        for (SchemaContributor contributor : contributors) {
            List<PersistentEntity> selected = List.copyOf(contributor.selectEntities(context, List.copyOf(remaining)));
            remaining.removeAll(selected);
            for (PersistentEntity entity : selected) {
                entityContributors.putIfAbsent(entity.getName(), contributor.getClass().getName());
            }
            if (!generates) {
                continue;
            }
            if (context.schemaGenerate() == SchemaGenerate.CREATE_DROP) {
                // in reverse contributor order, since a later contributor's objects can depend on an earlier one's,
                // keeping the order of each contributor's own statements
                drop.addAll(0, contributor.buildDropStatements(context, selected));
                beforeTablesDrop.addAll(0, contributor.buildBeforeTablesDropStatements(context, selected));
            }
            beforeTables.addAll(contributor.buildBeforeTablesStatements(context, selected));
            create.addAll(contributor.buildCreateStatements(context, selected));
        }
        return new SchemaContributions(remaining.toArray(PersistentEntity[]::new), List.copyOf(drop), List.copyOf(beforeTablesDrop),
            List.copyOf(beforeTables), List.copyOf(create), Collections.unmodifiableMap(entityContributors));
    }

    /**
     * @return Whether there are no tables to generate and no contributed statements
     */
    public boolean isEmpty() {
        return tableEntities.length == 0 && dropStatements.isEmpty() && beforeTablesDropStatements.isEmpty()
            && beforeTablesStatements.isEmpty() && createStatements.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SchemaContributions(PersistentEntity[] otherTables, List<String> otherDrop, List<String> otherBeforeTablesDrop,
                                                List<String> otherBeforeTables, List<String> otherCreate, Map<String, String> otherEntityContributors)
            && Arrays.equals(tableEntities, otherTables)
            && dropStatements.equals(otherDrop)
            && beforeTablesDropStatements.equals(otherBeforeTablesDrop)
            && beforeTablesStatements.equals(otherBeforeTables)
            && createStatements.equals(otherCreate)
            && entityContributors.equals(otherEntityContributors);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(tableEntities) + dropStatements.hashCode() + beforeTablesDropStatements.hashCode() * 3
            + beforeTablesStatements.hashCode() * 7 + createStatements.hashCode() * 17 + entityContributors.hashCode() * 31;
    }

    @Override
    public String toString() {
        return "SchemaContributions{tables=" + tableEntities.length + ", drop=" + dropStatements + ", beforeTablesDrop=" + beforeTablesDropStatements
            + ", beforeTables=" + beforeTablesStatements + ", create=" + createStatements + "}";
    }
}
