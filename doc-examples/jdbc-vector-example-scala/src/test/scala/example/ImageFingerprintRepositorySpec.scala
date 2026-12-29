package example

import io.micronaut.data.model.vector.BinaryVector
import io.micronaut.data.model.vector.search.ScoringFunction
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class ImageFingerprintRepositorySpec(repository: ImageFingerprintRepository):

  @Test
  def searchBinaryVectors(): Unit =
    repository.deleteAll()

    // tag::binary_vector[]
    val sunset = BinaryVector(Array(0xFF.toByte, 0x00.toByte)) // bits packed 8 per byte
    val sunsetCropped = BinaryVector.of(
      true, true, true, true, true, true, true, true,
      false, false, false, false, false, false, false, true)
    // end::binary_vector[]
    val forest = BinaryVector(Array(0x00.toByte, 0xFF.toByte))

    repository.save(ImageFingerprint("sunset", sunset))
    repository.save(ImageFingerprint("sunset-cropped", sunsetCropped))
    repository.save(ImageFingerprint("forest", forest))

    // tag::binary_search[]
    val similar = repository.searchTop3ByHashNear(sunset, 4.0).results.asScala.toList
    // end::binary_search[]
    assertEquals(List("sunset", "sunset-cropped"), similar.map(_.entity.name))
    assertEquals(List(0.0, 1.0), similar.map(_.score.value))

    val jaccard = repository.searchTop2ByHashNear(sunset, 1.0, ScoringFunction.JACCARD).results
    assertEquals("sunset-cropped", jaccard.get(1).entity.name)
    assertEquals(1.0 / 9, jaccard.get(1).score.value, 1e-6)
