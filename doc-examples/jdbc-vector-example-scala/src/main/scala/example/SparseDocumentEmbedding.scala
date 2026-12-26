package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, VectorShape, VectorStorage}
import io.micronaut.data.model.vector.Vector

@MappedEntity("sparse_document_embedding")
case class SparseDocumentEmbedding(
  @VectorStorage(length = 5, shape = VectorShape.SPARSE)
  embedding: Vector,
  @Id @GeneratedValue id: Long = 0
)
