package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, VectorIndex, VectorIndexType}
import io.micronaut.data.model.vector.Vector
import jakarta.persistence.Column

@MappedEntity("document_embedding")
case class DocumentEmbedding(
  @VectorIndex(
    vectorIndexType = VectorIndexType.IVF,
    distanceType = VectorIndexType.DistanceType.COSINE,
    accuracy = 90
  )
  @Column(length = 3)
  embedding: Vector,
  @Id @GeneratedValue id: Long = 0
)
