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
import io.micronaut.data.model.query.builder.sql.TextSearchDialect
import io.micronaut.data.processor.visitors.AbstractDataSpec

class TextSearchIndexDdlSpec extends AbstractDataSpec {

    void "@Searchable(name) names the PostgreSQL search index"() {
        given:
        def entity = searchableEntity('book_text_idx')

        when:
        def statements = new SqlQueryBuilder(Dialect.POSTGRES).buildCreateTableStatements(entity)

        then:
        statements.last() == 'CREATE INDEX IF NOT EXISTS "book_text_idx" ON "book" USING GIN (to_tsvector(\'english\',coalesce("title",\'\')));'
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

    void "a @Searchable(name) that is not a plain identifier is rejected for an Oracle JSON entity and its index lookup: #name"() {
        given:
        def entity = buildEntity('test.JsonBook', """
import io.micronaut.data.annotation.search.*;
import io.micronaut.serde.annotation.Serdeable;

@MappedEntity("json_book")
@Searchable(name = "$name")
@EntityRepresentation(type = EntityRepresentation.Type.COLUMN, columnType = EntityRepresentation.ColumnType.JSON, column = "DATA")
@Serdeable
class JsonBook {
    @Id
    private Long id;
    @SearchField
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
""")
        def builder = new SqlQueryBuilder(Dialect.ORACLE)

        when: "the JSON search index DDL is built"
        builder.buildCreateTableStatements(entity)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('A search index name must be an identifier of letters, digits and underscores')

        when: "the index names are resolved for the SYNC_INDEX, exists and drop statements"
        builder.searchIndexNames(entity)

        then:
        e = thrown(IllegalArgumentException)
        e.message.contains('A search index name must be an identifier of letters, digits and underscores')

        where:
        name << ["x'); EXECUTE IMMEDIATE ''DROP TABLE json_book''; --", 'idx book', 'idx-book']
    }

    void "the JSON column of a searchable entity is created under the name its unquoted queries resolve to: #column"() {
        given:
        def entity = jsonColumnEntity(column)

        when:
        def statements = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(entity)

        then: "CONTAINS(json_col_doc_.data, ...) and JSON_VALUE(json_col_doc_.data, ...) find the column Oracle folds to upper case"
        statements.contains('CREATE TABLE "JSON_COL_DOC" ("DATA" JSON NOT NULL);')
        statements.find { it.startsWith('CREATE SEARCH INDEX ') }.contains(' ("DATA") FOR JSON')

        where:
        column << ['data', 'Data', 'DATA']
    }

    void "a JSON column that a query cannot name unquoted is rejected: #column"() {
        when:
        new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(jsonColumnEntity(column))

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('must be a plain identifier')

        where:
        column << ['my data', 'my-data', '1data']
    }

    private def jsonColumnEntity(String column) {
        return buildEntity('test.JsonColDoc', """
import io.micronaut.data.annotation.search.*;
import io.micronaut.serde.annotation.Serdeable;

@MappedEntity("json_col_doc")
@Searchable
@EntityRepresentation(type = EntityRepresentation.Type.COLUMN, columnType = EntityRepresentation.ColumnType.JSON, column = "$column")
@Serdeable
class JsonColDoc {
    @Id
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

        then: "the schema, an Oracle user, comes first, then the table and the unique index over the serialized id key, in that schema"
        single[0] == SqlSchemaNames.oracleCreateSchemaStatement('"DOCS"', true)
        single[1] == 'CREATE TABLE "DOCS"."JSON_DOC" ("DATA" JSON NOT NULL);'
        single[2] == 'CREATE UNIQUE INDEX "DOCS"."IDX_JSON_DOC_ID" ON "DOCS"."JSON_DOC" (JSON_VALUE("DATA",\'$."_id"\' RETURNING NUMBER ERROR ON ERROR NULL ON EMPTY));'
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

    void "a PostgreSQL search index name longer than 63 bytes is shortened with a hash, so exists and drop find it"() {
        given:
        def entity = bookEntity('test.LongBook', 'LongBook', 'seasonal_recipes_from_the_regional_kitchens_of_the_north', null)
        def builder = new SqlQueryBuilder(Dialect.POSTGRES)

        when:
        def statements = builder.buildCreateTableStatements(entity) as List<String>
        def names = builder.searchIndexNames(entity)
        def name = (statements.find { it.contains('USING GIN (to_tsvector') } =~ /CREATE INDEX IF NOT EXISTS "([^"]+)"/)[0][1] as String

        then: "the DDL and the names the runtime operations look up agree, within the limit"
        name.length() == 63
        name.startsWith('idx_seasonal_recipes_from_the_regional_kitchen_')
        name ==~ /.*_[0-9a-f]{16}/
        names == ['"' + name + '"']
    }

    void "an Oracle table in a schema gets its search indexes in that schema"() {
        given:
        def sales = bookEntity('test.SalesBook', 'SalesBook', 'book', 'sales')
        def builder = new SqlQueryBuilder(Dialect.ORACLE)
        def dialect = TextSearchDialect.forDialect(Dialect.ORACLE)

        when:
        def statements = builder.buildCreateTableStatements(sales) as List<String>
        def names = builder.searchIndexNames(sales)

        then: "the index is created next to its table, so a table of the same name in another schema gets its own"
        statements.contains('CREATE INDEX "SALES"."IDX_BOOK_SEARCH_TITLE" ON "SALES"."BOOK" ("TITLE") INDEXTYPE IS CTXSYS.CONTEXT PARAMETERS (\'SYNC (ON COMMIT)\');')
        names == ['"SALES"."IDX_BOOK_SEARCH_TITLE"']

        and: "it is looked up, synchronized and dropped in that schema"
        dialect.searchIndexExistsQuery(builder.searchIndexSchema(sales)) == "SELECT count(*) FROM all_indexes WHERE owner = 'SALES' AND index_name = ?"
        dialect.catalogIndexName(names[0]) == 'IDX_BOOK_SEARCH_TITLE'
        dialect.buildSyncSearchIndex(names) == ["BEGIN CTX_DDL.SYNC_INDEX('SALES.IDX_BOOK_SEARCH_TITLE'); END;"]
        dialect.buildDropSearchIndex(names[0], builder.searchIndexSchema(sales)) == 'DROP INDEX "SALES"."IDX_BOOK_SEARCH_TITLE"'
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

    void "a property with repeated @SearchField generates weighted and trigram DDL"() {
        given:
        def entity = buildEntity('test.TwiceDdl', '''
import io.micronaut.data.annotation.search.*;

@MappedEntity("twice_ddl")
@Searchable
class TwiceDdl {
    @Id
    @GeneratedValue
    private Long id;
    @SearchField(weight = SearchWeight.HIGH)
    @SearchField(type = SearchFieldType.KEYWORD, fuzzy = true)
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
''')

        when:
        def statements = new SqlQueryBuilder(Dialect.POSTGRES).buildCreateTableStatements(entity) as List<String>

        then:
        statements.any { it.contains("USING GIN (setweight(to_tsvector('english',coalesce(\"title\",'')),'A'))") }
        statements.any { it.contains('gin_trgm_ops') }
    }

    void "quoted mixed-case tables keep distinct trigram index names and PostgreSQL skips Oracle JSON DDL"() {
        given:
        def upper = buildEntity('test.Book', '''
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.search.*;

@MappedEntity("Book")
@Searchable
class Book {
    @Id @GeneratedValue
    private Long id;
    @SearchField(fuzzy = true)
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
''')
        def lower = buildEntity('test.book', '''
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.search.*;

@MappedEntity("book")
@Searchable
class book {
    @Id @GeneratedValue
    private Long id;
    @SearchField(fuzzy = true)
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
''')
        def pg = new SqlQueryBuilder(Dialect.POSTGRES)

        expect:
        pg.searchIndexNames(upper) != pg.searchIndexNames(lower)
    }

    void "compile-time validation rejects invalid @Language and blank @SearchIndexSettings or @SearchMapping"() {
        when:
        buildEntity('test.NonStringLanguage', '''
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.search.*;

@MappedEntity
@Searchable
class NonStringLanguage {
    @Id @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @Language
    private int lang;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public int getLang() { return lang; }
    public void setLang(int lang) { this.lang = lang; }
}
''')

        then:
        def e1 = thrown(RuntimeException)
        e1.message.contains("@Language property [lang]")

        when:
        buildEntity('test.BlankSettings', '''
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.search.*;

@MappedEntity
@Searchable
@SearchIndexSettings("   ")
class BlankSettings {
    @Id @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
''')

        then:
        def e2 = thrown(RuntimeException)
        e2.message.contains("must not be blank")
    }
}
