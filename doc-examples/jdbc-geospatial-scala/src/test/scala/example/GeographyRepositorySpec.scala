package example

import io.micronaut.data.model.geo.{MultiPoint, Point}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals}
import org.junit.jupiter.api.Test

import java.util

@MicronautTest
class GeographyRepositorySpec(jsonRepository: GeographyEntityJsonRepository, wktRepository: GeographyEntityWktRepository):

  private val points = MultiPoint(util.List.of(Point(21, 22), Point(23, 24)))

  @Test
  def testCrudWhenJsonConversionUsed(): Unit =
    val saved = jsonRepository.save(GeographyEntityJson(Point(10, 11), points))
    assertNotEquals(0L, saved.id)
    assertEquals(saved, jsonRepository.findById(saved.id).orElseThrow())

    val moved = jsonRepository.update(saved.copy(point = Point(31, 32)))
    assertEquals(moved, jsonRepository.findById(saved.id).orElseThrow())

    val single = jsonRepository.update(moved.copy(multiPoint = null))
    assertEquals(single, jsonRepository.findById(saved.id).orElseThrow())

  @Test
  def testCrudWhenWktConversionUsed(): Unit =
    val saved = wktRepository.save(GeographyEntityWkt(Point(10, 11), points))
    assertNotEquals(0L, saved.id)
    assertEquals(saved, wktRepository.findById(saved.id).orElseThrow())

    val moved = wktRepository.update(saved.copy(point = Point(31, 32)))
    assertEquals(moved, wktRepository.findById(saved.id).orElseThrow())

    val single = wktRepository.update(moved.copy(multiPoint = null))
    assertEquals(single, wktRepository.findById(saved.id).orElseThrow())
