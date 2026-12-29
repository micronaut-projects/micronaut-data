package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, VectorIndex, VectorIndexType, VectorStorage}
import io.micronaut.data.model.vector.BinaryVector

@MappedEntity("image_fingerprint")
case class ImageFingerprint(
  name: String,
  @VectorStorage(length = 16) // VECTOR(16, BINARY): 16 bits
  @VectorIndex(vectorIndexType = VectorIndexType.IVF, distanceType = VectorIndexType.DistanceType.HAMMING)
  hash: BinaryVector,
  @Id @GeneratedValue id: Long = 0
)
