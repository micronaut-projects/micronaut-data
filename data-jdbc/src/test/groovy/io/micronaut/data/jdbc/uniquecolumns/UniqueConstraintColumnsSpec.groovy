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
package io.micronaut.data.jdbc.uniquecolumns

import io.micronaut.data.annotation.Reservable
import io.micronaut.data.exceptions.MappingException
import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.model.query.builder.sql.SqlSchemaCreateOptions
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.schema.sql.SqlIndexMapping
import io.micronaut.data.model.schema.sql.SqlTableDistribution
import io.micronaut.data.model.schema.sql.SqlTableMapping
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.JoinColumns
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import spock.lang.Specification

class UniqueConstraintColumnsSpec extends Specification {

    void 'resolving names retains distribution and unique constraints'() {
        given:
        def distribution = new SqlTableDistribution(SqlTableDistribution.Type.SHARDED, ['tenant_id'], null, null)
        def unique = new SqlIndexMapping('uk_${suffix}', true, ['code_${suffix}'] as String[])
        def table = new SqlTableMapping(null, 'item_${suffix}', false, SqlTableMapping.TableType.MAIN,
                [], [], [], [], [], [unique], distribution)

        when:
        def resolved = table.withNames { it.replace('${suffix}', 'one') }

        then:
        resolved.name() == 'item_one'
        resolved.uniqueConstraints()[0].name() == 'uk_one'
        resolved.uniqueConstraints()[0].columns() == ['code_one'] as String[]
        resolved.distribution() == distribution
    }

    void 'unique join columns and table constraints on join columns are mapped'() {
        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(JoinUniqueItem), Dialect.POSTGRES).first()

        then:"The unique join column is a single column constraint, the join column without unique is not unique"
        mapping.uniqueConstraints()*.columns() == [['passport_id'] as String[], ['owner_id', 'code'] as String[]]
        mapping.uniqueConstraints()[0].name() ==~ /UK_JOIN_UNIQUE_ITEM_\w+/
        mapping.uniqueConstraints()[1].name() == 'uk_join_unique_item_owner_code'
        mapping.uniqueConstraints().every { it.unique() }
    }

    void 'a unique join column of a composite join is a single column constraint'() {
        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(CompositeJoinItem), Dialect.POSTGRES).first()

        then:"Both join columns are stored, only the one declared unique is a unique constraint"
        mapping.columns()*.name.containsAll(['owner_a', 'owner_b'])
        mapping.uniqueConstraints()*.columns() == [['owner_a'] as String[]]
    }

    void 'a unique component of an embedded id is a unique constraint'() {
        given:
        def entity = new RuntimePersistentEntity(UniqueComponentItem)
        def builder = new SqlQueryBuilder(Dialect.H2)

        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first()
        def statements = builder.buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.H2,
                SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)) as List<String>

        then:"Only the component declared unique gets a unique constraint"
        mapping.primaryKeyColumns()*.name == ['carrier', 'tracking_no']
        mapping.uniqueConstraints()*.columns() == [['tracking_no'] as String[]]
        statements.count { it.startsWith('CREATE UNIQUE INDEX') && it.contains('(`tracking_no`)') } == 1
        statements.count { it.startsWith('CREATE UNIQUE INDEX') } == 1
    }

    void 'a unique constraint on the primary key columns is not created'() {
        given:
        def entity = new RuntimePersistentEntity(type)
        def builder = new SqlQueryBuilder(Dialect.ORACLE)

        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.ORACLE).first()
        def statements = builder.buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.ORACLE,
                SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)) as List<String>

        then:"The primary key already indexes the columns, Oracle rejects a second index on them"
        mapping.primaryKeyColumns()*.name == primaryKey
        mapping.uniqueConstraints()*.columns()*.toList() == unique
        statements.count { it.contains('UNIQUE INDEX') } == unique.size()

        where:
        type                    | primaryKey                   | unique
        SingleUniqueComponentItem | ['tracking_no']            | []
        PrimaryKeyConstraintItem  | ['carrier', 'tracking_no'] | [['label']]
    }

    void 'a unique constraint on a byte array id is kept for MySQL, which creates the table without a primary key: #type.simpleName'() {
        given:
        def entity = new RuntimePersistentEntity(type)

        when:
        def mysql = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.MYSQL).first()
        def mysqlStatements = new SqlQueryBuilder(Dialect.MYSQL).buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.MYSQL,
                SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)) as List<String>
        def oracle = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.ORACLE).first()
        def oracleStatements = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.ORACLE,
                SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)) as List<String>

        then:"MySQL has no primary key, the unique index is the only one keeping the ids unique"
        mysqlStatements.every { !it.contains('PRIMARY KEY') }
        mysql.uniqueConstraints()*.columns()*.toList() == [['id']]
        mysqlStatements.count { it.startsWith('CREATE UNIQUE INDEX') && it.contains('(`id`)') } == 1

        and:"Oracle declares the primary key, a second index on it is rejected"
        oracleStatements.any { it.contains('PRIMARY KEY') }
        oracle.uniqueConstraints().isEmpty()
        oracleStatements.every { !it.contains('UNIQUE INDEX') }

        where:"The uniqueness is declared by the table or only by the column of the id"
        type << [BinaryIdUniqueItem, BinaryIdColumnUniqueItem]
    }

    void 'a unique constraint on the primary key columns is skipped only when the table declares the primary key for #dialect'() {
        given:
        def builder = new SqlQueryBuilder(dialect)
        def options = SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)

        expect:"The mapping, validated as declared, keeps the constraint exactly when the created table has no primary key"
        [BinaryIdUniqueItem, BinaryIdColumnUniqueItem, AssignedIdColumnUniqueItem, SingleUniqueComponentItem,
         PrimaryKeyConstraintItem, GeneratedIdUniqueItem].every { type ->
            def entity = new RuntimePersistentEntity(type)
            def mapping = SqlSchemaUtils.getSqlTableMappings(entity, dialect).first()
            def statements = builder.buildCreateTableStatements([], [entity] as PersistentEntity[], dialect, options) as List<String>
            def primaryKey = mapping.primaryKeyColumns()*.name.toSet()
            boolean declaresPrimaryKey = statements.any { it.contains('PRIMARY KEY') }
            boolean keepsPrimaryKeyConstraint = mapping.uniqueConstraints().any { it.columns().toList().toSet() == primaryKey }
            declaresPrimaryKey != keepsPrimaryKeyConstraint
        }

        where:
        dialect << Dialect.values()
    }

    void 'unique constraints on the same columns are created once, with the explicit name'() {
        given:
        def entity = new RuntimePersistentEntity(DuplicateUniqueItem)

        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.ORACLE).first()
        def statements = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.ORACLE,
                SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)) as List<String>
        def uniqueIndexes = statements.findAll { it.startsWith('CREATE UNIQUE INDEX') }

        then:"@Column(unique = true) on email gives way to the named constraint, the first of two named constraints on (a, b) is kept"
        mapping.uniqueConstraints().collect { [it.name(), it.columns().toList()] } == [
                ['uk_duplicate_email', ['email']],
                ['uk_duplicate_a_b', ['a', 'b']]
        ]
        uniqueIndexes.size() == 2
        uniqueIndexes[0] == 'CREATE UNIQUE INDEX "UK_DUPLICATE_EMAIL" ON "DUPLICATE_UNIQUE_ITEM" ("EMAIL")'
        uniqueIndexes[1] == 'CREATE UNIQUE INDEX "UK_DUPLICATE_A_B" ON "DUPLICATE_UNIQUE_ITEM" ("A", "B")'
        uniqueIndexes.every { !it.contains('UK_DUPLICATE_B_A') }
    }

    void 'Oracle creates a single index per column list for #type.simpleName'() {
        given:
        def entity = new RuntimePersistentEntity(type)

        when:
        def mapping = SqlSchemaUtils.withUniqueConstraintIndexes(SqlSchemaUtils.getSqlTableMappings(entity, Dialect.ORACLE).first())
        def indexes = createdIndexes(entity, Dialect.ORACLE, true)
        def primaryKey = mapping.primaryKeyColumns()*.name*.toUpperCase()

        then:"The validated unique constraints and indexes are the created ones"
        mapping.uniqueConstraints()*.name()*.toUpperCase() == uniqueConstraints
        mapping.indexes().collect { (it.unique() ? 'UNIQUE ' : '') + it.name().toUpperCase() } == declaredIndexes
        indexes.collect { (it[1] ? 'UNIQUE ' : '') + it[0] } == created

        and:"No created index repeats the column list of the primary key or of another index (ORA-01408)"
        indexes.every { it[2] != primaryKey }
        indexes.collect { it[2] }.toSet().size() == indexes.size()

        where:
        type                       | uniqueConstraints                          | declaredIndexes                | created
        AssignedIdColumnUniqueItem | []                                         | []                             | []
        UniqueIndexColumnItem      | []                                         | ['UNIQUE IDX_UNIQUE_EMAIL']    | ['UNIQUE IDX_UNIQUE_EMAIL']
        UniqueIndexConstraintItem  | []                                         | ['UNIQUE IDX_UNIQUE_A_B']      | ['UNIQUE IDX_UNIQUE_A_B']
        PlainIndexColumnItem       | []                                         | ['UNIQUE IDX_PLAIN_EMAIL']     | ['UNIQUE IDX_PLAIN_EMAIL']
        PlainIndexOtherOrderItem   | ['UK_PLAIN_B_A']                           | ['IDX_PLAIN_A_B']              | ['IDX_PLAIN_A_B', 'UNIQUE UK_PLAIN_B_A']
        DuplicateUniqueItem        | ['UK_DUPLICATE_EMAIL', 'UK_DUPLICATE_A_B'] | []                             | ['UNIQUE UK_DUPLICATE_EMAIL', 'UNIQUE UK_DUPLICATE_A_B']
        UncoveredUniqueItem        | ['UK_UNCOVERED_CODE']                      | ['IDX_UNCOVERED_EMAIL']        | ['IDX_UNCOVERED_EMAIL', 'UNIQUE UK_UNCOVERED_CODE']
    }

    void 'a declared index on the columns of a unique constraint is created unique only with the unique constraints for #dialect'() {
        given:
        def entity = new RuntimePersistentEntity(PlainIndexColumnItem)

        expect:"With the unique constraints the declared index enforces the uniqueness, a single index for every database"
        createdIndexes(entity, dialect, true).collect { [it[0].toLowerCase(), it[1], it[2]*.toLowerCase()] } == [['idx_plain_email', true, ['email']]]

        and:"Without them the declared index is created as declared"
        createdIndexes(entity, dialect, false).collect { [it[0].toLowerCase(), it[1], it[2]*.toLowerCase()] } == [['idx_plain_email', false, ['email']]]

        where:
        dialect << [Dialect.ORACLE, Dialect.POSTGRES, Dialect.H2, Dialect.MYSQL, Dialect.SQL_SERVER]
    }

    private static List<List<Object>> createdIndexes(PersistentEntity entity, Dialect dialect, boolean uniqueConstraints) {
        def statements = new SqlQueryBuilder(dialect).buildCreateTableStatements([], [entity] as PersistentEntity[], dialect,
                SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(uniqueConstraints)) as List<String>
        return statements.collect { it =~ /^CREATE (UNIQUE )?INDEX ["`\[]?(\w+)["`\]]? ON \S+ \((.*)\);?$/ }.findAll { it.matches() }.collect {
            [it.group(2), it.group(1) != null, it.group(3).replaceAll(/["`\[\]]/, '').split(', ?').toList()]
        }
    }

    void 'unique constraint column is resolved by the exact name when columns differ only by the case'() {
        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(CaseUniqueItem), Dialect.POSTGRES).first()

        then:
        mapping.uniqueConstraints().size() == 1
        mapping.uniqueConstraints().first().columns() == ['code'] as String[]
    }

    void 'generated unique constraint names of columns differing only by the case are distinct'() {
        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(DistinctUniqueNamesItem), Dialect.POSTGRES).first()
        def names = mapping.uniqueConstraints()*.name()

        then:
        names.size() == 2
        names.toSet().size() == 2
        names.every { it.length() <= 30 }
    }

    void 'generated unique constraint names of different column lists are distinct'() {
        when:"The column lists a_b and (a, b) have the same readable name"
        def mapping = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(ColumnListUniqueItem), Dialect.POSTGRES).first()
        def names = mapping.uniqueConstraints()*.name()

        then:
        mapping.uniqueConstraints()*.columns() == [['a_b'] as String[], ['a', 'b'] as String[]]
        names.toSet().size() == 2
        names.every { it.startsWith('UK_ITEM_A_B_') && it.length() <= 30 }
    }

    void 'unique constraint column not matching a single column is kept as declared'() {
        when:"The name matches more columns case-insensitively or no column, the mapping must not fail since unique constraints are opt-in"
        def ambiguous = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(AmbiguousUniqueItem), Dialect.POSTGRES).first()
        def unknown = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(UnknownUniqueItem), Dialect.POSTGRES).first()

        then:
        ambiguous.uniqueConstraints().first().columns() == ['CODE'] as String[]
        unknown.uniqueConstraints().first().columns() == ['missing'] as String[]
    }

    void 'unique constraint columns are resolved by the property name and the quoted name'() {
        when:
        def mapping = SqlSchemaUtils.getSqlTableMappings(new RuntimePersistentEntity(PropertyUniqueItem), Dialect.POSTGRES).first()

        then:
        mapping.uniqueConstraints()*.columns() == [['first_name', 'last_name'] as String[], ['last_name'] as String[]]
    }

    void 'unique constraints are created after the table only when enabled by the options'() {
        given:
        def builder = new SqlQueryBuilder(Dialect.POSTGRES)
        def entity = new RuntimePersistentEntity(ColumnListUniqueItem)
        def options = SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true)

        when:
        def defaultStatements = builder.buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.POSTGRES) as List<String>
        def statements = builder.buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.POSTGRES, options) as List<String>
        def singleStatements = builder.buildCreateTableStatements(entity, [], options) as List<String>
        def batch = builder.buildBatchCreateTableStatement([], options, entity)

        then:
        defaultStatements.every { !it.contains('UNIQUE INDEX') }
        statements.size() == defaultStatements.size() + 2
        statements.take(defaultStatements.size()) == defaultStatements
        statements.drop(defaultStatements.size()).every { it.startsWith('CREATE UNIQUE INDEX') }
        singleStatements.count { it.startsWith('CREATE UNIQUE INDEX') } == 2
        batch.count('CREATE UNIQUE INDEX') == 2
    }

    void 'reservable column in a unique constraint fails only when the unique constraints are generated'() {
        given:
        def entity = new RuntimePersistentEntity(ReservableUniqueItem)

        def builder = new SqlQueryBuilder(Dialect.ORACLE)

        when:"The mapping is resolved and the tables are created without the unique constraints"
        SqlSchemaUtils.getSqlTableMappings(entity, Dialect.ORACLE)
        def statements = builder.buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.ORACLE)

        then:
        noExceptionThrown()
        statements.every { !it.contains('UNIQUE INDEX') }

        when:"The tables are created with the unique constraints"
        builder.buildCreateTableStatements([], [entity] as PersistentEntity[], Dialect.ORACLE, SqlSchemaCreateOptions.DEFAULT.withUniqueConstraints(true))

        then:
        def e = thrown(MappingException)
        e.message.contains('@Reservable column [quantity] of table [reservable_unique_item] cannot be indexed')
    }
}

@Entity
@Table(name = "unique_owner")
class UniqueOwner {
    @Id
    Long id
}

@Entity
@Table(name = "join_unique_item", uniqueConstraints = @UniqueConstraint(name = "uk_join_unique_item_owner_code", columnNames = ["owner_id", "code"]))
class JoinUniqueItem {
    @Id
    Long id
    String code
    @OneToOne
    @JoinColumn(name = "passport_id", unique = true)
    UniqueOwner passport
    @ManyToOne
    UniqueOwner owner
}

@Embeddable
class CompositeOwnerId {
    Long a
    Long b
}

@Entity
@Table(name = "composite_owner")
class CompositeOwner {
    @EmbeddedId
    CompositeOwnerId id
}

@Entity
@Table(name = "composite_join_item")
class CompositeJoinItem {
    @Id
    Long id
    @ManyToOne
    @JoinColumns([
            @JoinColumn(name = "owner_a", referencedColumnName = "a", unique = true),
            @JoinColumn(name = "owner_b", referencedColumnName = "b")
    ])
    CompositeOwner owner
}

@Entity
@Table(name = "distinct_unique_item")
class DistinctUniqueNamesItem {
    @Id
    Long id
    @Column(name = "Code", unique = true)
    String upperCode
    @Column(unique = true)
    String code
}

@Entity
@Table(name = "item", uniqueConstraints = [
        @UniqueConstraint(columnNames = "a_b"),
        @UniqueConstraint(columnNames = ["a", "b"])
])
class ColumnListUniqueItem {
    @Id
    Long id
    @Column(name = "a_b")
    String ab
    String a
    String b
}

@Entity
@Table(name = "unknown_unique_item", uniqueConstraints = @UniqueConstraint(columnNames = "missing"))
class UnknownUniqueItem {
    @Id
    Long id
    String code
}

@Entity
@Table(name = "property_unique_item", uniqueConstraints = [
        @UniqueConstraint(columnNames = ["firstName", "lastName"]),
        @UniqueConstraint(columnNames = "\"last_name\"")
])
class PropertyUniqueItem {
    @Id
    Long id
    String firstName
    String lastName
}

@Entity
@Table(name = "reservable_unique_item")
class ReservableUniqueItem {
    @Id
    Long id
    @Reservable
    @Column(unique = true)
    Integer quantity
}

@Entity
@Table(name = "case_unique_item", uniqueConstraints = @UniqueConstraint(columnNames = "code"))
class CaseUniqueItem {
    @Id
    Long id
    @Column(name = "Code")
    String upperCode
    String code
}

@Entity
@Table(name = "ambiguous_unique_item", uniqueConstraints = @UniqueConstraint(columnNames = "CODE"))
class AmbiguousUniqueItem {
    @Id
    Long id
    @Column(name = "Code")
    String upperCode
    String code
}

@Embeddable
class UniqueComponentId {
    Long carrier
    @Column(name = "tracking_no", unique = true)
    String trackingNo
}

@Entity
@Table(name = "unique_component_item")
class UniqueComponentItem {
    @EmbeddedId
    UniqueComponentId id
    String label
}

@Embeddable
class SingleUniqueComponentId {
    @Column(name = "tracking_no", unique = true)
    String trackingNo
}

@Entity
@Table(name = "single_unique_component_item")
class SingleUniqueComponentItem {
    @EmbeddedId
    SingleUniqueComponentId id
    String label
}

@Embeddable
class PrimaryKeyConstraintId {
    Long carrier
    @Column(name = "tracking_no")
    String trackingNo
}

@Entity
@Table(name = "primary_key_constraint_item", uniqueConstraints = [
        @UniqueConstraint(columnNames = ["tracking_no", "carrier"]),
        @UniqueConstraint(columnNames = "label")
])
class PrimaryKeyConstraintItem {
    @EmbeddedId
    PrimaryKeyConstraintId id
    String label
}

@Entity
@Table(name = "binary_id_unique_item", uniqueConstraints = @UniqueConstraint(columnNames = "id"))
class BinaryIdUniqueItem {
    @Id
    @Column(columnDefinition = "VARBINARY(16)")
    byte[] id
    String label
}

@Entity
@Table(name = "generated_id_unique_item", uniqueConstraints = @UniqueConstraint(columnNames = "id"))
class GeneratedIdUniqueItem {
    @Id
    @jakarta.persistence.GeneratedValue
    Long id
    String label
}

@Entity
@Table(name = "binary_id_column_unique_item")
class BinaryIdColumnUniqueItem {
    @Id
    @Column(columnDefinition = "VARBINARY(16)", unique = true)
    byte[] id
    String label
}

@Entity
@Table(name = "assigned_id_column_unique_item")
class AssignedIdColumnUniqueItem {
    @Id
    @Column(unique = true)
    Long id
    String label
}

@Entity
@Table(name = "duplicate_unique_item", uniqueConstraints = [
        @UniqueConstraint(name = "uk_duplicate_email", columnNames = "email"),
        @UniqueConstraint(name = "uk_duplicate_a_b", columnNames = ["a", "b"]),
        @UniqueConstraint(name = "uk_duplicate_b_a", columnNames = ["b", "a"])
])
class DuplicateUniqueItem {
    @Id
    Long id
    @Column(unique = true)
    String email
    String a
    String b
}

@Entity
@Table(name = "unique_index_column_item", indexes = @jakarta.persistence.Index(name = "idx_unique_email", columnList = "email", unique = true))
class UniqueIndexColumnItem {
    @Id
    Long id
    @Column(unique = true)
    String email
}

@Entity
@Table(name = "unique_index_constraint_item",
        indexes = @jakarta.persistence.Index(name = "idx_unique_a_b", columnList = "a, b", unique = true),
        uniqueConstraints = @UniqueConstraint(name = "uk_unique_b_a", columnNames = ["b", "a"]))
class UniqueIndexConstraintItem {
    @Id
    Long id
    String a
    String b
}

@Entity
@Table(name = "plain_index_column_item", indexes = @jakarta.persistence.Index(name = "idx_plain_email", columnList = "email"))
class PlainIndexColumnItem {
    @Id
    Long id
    @Column(unique = true)
    String email
}

@Entity
@Table(name = "plain_index_other_order_item",
        indexes = @jakarta.persistence.Index(name = "idx_plain_a_b", columnList = "a, b"),
        uniqueConstraints = @UniqueConstraint(name = "uk_plain_b_a", columnNames = ["b", "a"]))
class PlainIndexOtherOrderItem {
    @Id
    Long id
    String a
    String b
}

@Entity
@Table(name = "uncovered_unique_item", indexes = @jakarta.persistence.Index(name = "idx_uncovered_email", columnList = "email"),
        uniqueConstraints = @UniqueConstraint(name = "uk_uncovered_code", columnNames = "code"))
class UncoveredUniqueItem {
    @Id
    Long id
    String email
    String code
}
