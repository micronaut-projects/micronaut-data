package example

import io.micronaut.data.jdbc.config.JdbcSchemaContributor
import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.runtime.schema.SchemaContext
import jakarta.inject.Singleton

import java.util

// tag::contributor[]
@Singleton
class BookTitlesViewContributor extends JdbcSchemaContributor: // <1>

  override def buildCreateStatements(
    context: SchemaContext,
    entities: util.List[PersistentEntity]
  ): util.List[String] =
    if hasBookTable(context) then
      util.List.of("CREATE VIEW book_titles AS SELECT id, title FROM book") // <3>
    else
      util.List.of() // <2>

  override def buildDropStatements(
    context: SchemaContext,
    entities: util.List[PersistentEntity]
  ): util.List[String] =
    if hasBookTable(context) then
      util.List.of("DROP VIEW IF EXISTS book_titles") // <4>
    else
      util.List.of()

  private def hasBookTable(context: SchemaContext): Boolean =
    context.entities.stream.anyMatch(_.getSimpleName == "Book")
// end::contributor[]
