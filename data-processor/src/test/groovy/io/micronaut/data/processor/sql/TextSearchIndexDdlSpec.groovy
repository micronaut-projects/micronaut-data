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
package io.micronaut.data.processor.sql

import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.model.query.builder.sql.SqlSchemaNames
import io.micronaut.data.processor.visitors.AbstractDataSpec

class TextSearchIndexDdlSpec extends AbstractDataSpec {

    void "@Searchable(name) names the PostgreSQL search index"() {
        given:
        def entity = searchableEntity('book_text_idx')

        when:
        def statements = new SqlQueryBuilder(Dialect.POSTGRES).buildCreateTableStatements(entity)

        then:
        statements.last() == 'CREATE INDEX IF NOT EXISTS "book_text_idx" ON "book" USING GIN (to_tsvector(\'english\',"title"));'
    }

    void "@Searchable(name) prefixes the Oracle CONTEXT index of each search field"() {
        given:
        def entity = searchableEntity('book_text_idx')

        when:
        def statements = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(entity)

        then:
        statements.contains('CREATE INDEX "BOOK_TEXT_IDX_TITLE" ON "BOOK" ("TITLE") INDEXTYPE IS CTXSYS.CONTEXT PARAMETERS (\'SYNC (ON COMMIT)\');')
    }

    void "a @Searchable(name) that is not a plain identifier is rejected instead of changing the #dialect index DDL"() {
        given:
        def entity = searchableEntity(name)

        when:
        new SqlQueryBuilder(dialect).buildCreateTableStatements(entity)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('A search index name must be an identifier of letters, digits and underscores')

        where:
        [name, dialect] << [['idx\\"; DROP TABLE book; --', 'idx book', '1idx', 'idx-book'], [Dialect.POSTGRES, Dialect.ORACLE]].combinations()
    }

    void "a searchable JSON entity in a schema creates the schema before its table"() {
        given:
        def entity = buildEntity('test.JsonDoc', '''
import io.micronaut.data.annotation.search.*;
import io.micronaut.serde.annotation.Serdeable;
import com.fasterxml.jackson.annotation.JsonProperty;

@MappedEntity(value = "json_doc", schema = "docs")
@Searchable
@EntityRepresentation(type = EntityRepresentation.Type.COLUMN, columnType = EntityRepresentation.ColumnType.JSON, column = "DATA")
@Serdeable
class JsonDoc {
    @Id
    @JsonProperty("_id")
    private Long id;

    @SearchField
    private String title;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }
}
''')
        def builder = new SqlQueryBuilder(Dialect.ORACLE)

        when:
        def single = builder.buildCreateTableStatements(entity)

        then: "the schema, an Oracle user, comes first, then the table and the unique index over the serialized id key"
        single[0] == SqlSchemaNames.oracleCreateSchemaStatement('"DOCS"', true)
        single[1] == 'CREATE TABLE "DOCS"."JSON_DOC" ("DATA" JSON NOT NULL);'
        single[2] == 'CREATE UNIQUE INDEX "IDX_JSON_DOC_ID" ON "DOCS"."JSON_DOC" (JSON_VALUE("DATA",\'$."_id"\' RETURNING NUMBER ERROR ON ERROR NULL ON EMPTY));'
        single[3].startsWith('CREATE SEARCH INDEX ')

        when:
        def several = builder.buildCreateTableStatements([entity] as io.micronaut.data.model.PersistentEntity[], Dialect.ORACLE)

        then:
        several[0] == single[0]
        several[1] == single[1]
        several[2] == single[2]
    }

    void "two tables of the same name in two schemas each get their table and their search index"() {
        given:
        def sales = bookEntity('test.SalesBook', 'SalesBook', 'book', 'sales')
        def archive = bookEntity('test.ArchiveBook', 'ArchiveBook', 'book', 'archive')

        when:
        def statements = new SqlQueryBuilder(Dialect.POSTGRES).buildCreateTableStatements([sales, archive] as io.micronaut.data.model.PersistentEntity[], Dialect.POSTGRES) as List<String>
        def salesTable = statements.findIndexOf { it.startsWith('CREATE TABLE "sales"."book"') }
        def archiveTable = statements.findIndexOf { it.startsWith('CREATE TABLE "archive"."book"') }
        def salesIndex = statements.findIndexOf { it.contains('ON "sales"."book" USING GIN') }
        def archiveIndex = statements.findIndexOf { it.contains('ON "archive"."book" USING GIN') }

        then: "both tables are created before their indexes"
        salesTable >= 0
        archiveTable >= 0
        salesIndex > salesTable
        archiveIndex > archiveTable
    }

    void "quoted tables that differ only in case get distinct search index names"() {
        given:
        def upper = bookEntity('test.UpperBook', 'UpperBook', 'Book', null)
        def lower = bookEntity('test.LowerBook', 'LowerBook', 'book', null)

        when:
        def statements = new SqlQueryBuilder(Dialect.POSTGRES).buildCreateTableStatements([upper, lower] as io.micronaut.data.model.PersistentEntity[], Dialect.POSTGRES) as List<String>

        then:
        statements.any { it.startsWith('CREATE INDEX IF NOT EXISTS "idx_Book_search" ON "Book"') }
        statements.any { it.startsWith('CREATE INDEX IF NOT EXISTS "idx_book_search" ON "book"') }
    }

    private def bookEntity(String className, String simpleName, String table, String schema) {
        String schemaMember = schema == null ? '' : ', schema = "' + schema + '"'
        return buildEntity(className, """
import io.micronaut.data.annotation.search.*;

@MappedEntity(value = "$table"$schemaMember)
@Searchable
class $simpleName {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
""")
    }

    private def searchableEntity(String indexName) {
        return buildEntity('test.Book', """
import io.micronaut.data.annotation.search.*;

@MappedEntity("book")
@Searchable(name = "$indexName")
class Book {
    @Id
    @GeneratedValue
    private Long id;

    @SearchField
    private String title;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }
}
""")
    }

    void "a JSON identity key that is not a plain identifier is a quoted path step"() {
        given:
        def entity = buildEntity('test.KeyDoc', '''
import io.micronaut.data.annotation.search.*;
import io.micronaut.serde.annotation.Serdeable;
import com.fasterxml.jackson.annotation.JsonProperty;

@MappedEntity("key_doc")
@Searchable
@EntityRepresentation(type = EntityRepresentation.Type.COLUMN, columnType = EntityRepresentation.ColumnType.JSON, column = "DATA")
@Serdeable
class KeyDoc {
    @Id
    @JsonProperty("doc-id")
    private String id;

    @SearchField
    private String title;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
''')

        expect: "a String identity keeps the default VARCHAR2"
        new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(entity).find { it.startsWith('CREATE UNIQUE INDEX') } ==
                'CREATE UNIQUE INDEX "IDX_KEY_DOC_ID" ON "KEY_DOC" (JSON_VALUE("DATA",\'$."doc-id"\' ERROR ON ERROR NULL ON EMPTY));'
    }
}
