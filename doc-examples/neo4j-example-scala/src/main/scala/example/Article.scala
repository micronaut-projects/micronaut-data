package example

// tag::article[]
import io.micronaut.data.annotation.{Id, Index, Version}
import io.micronaut.data.graph.annotation.Node

@Node
@Index(columns = Array("author")) // <1>
case class Article(
  @Id slug: String, // <2>
  title: String,
  author: String,
  @Version version: java.lang.Long = null // <3>
)
// end::article[]
