package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized
import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class PetRepositorySpec extends Neo4jTest:

  @Inject
  var petRepository: PetRepository = uninitialized

  @AfterEach
  def cleanup(): Unit = petRepository.deleteAll()

  @Test
  def testSchemaless(): Unit =
    // tag::schemaless[]
    val dino = Pet("Dino")
    dino.set("goesInPatch", true) // <1>
    dino.set("legs", 4)
    petRepository.save(dino)

    val found = petRepository.findById("Dino").orElseThrow()
    val goesInPatch = found.get("goesInPatch") // <2>

    val inPatch = petRepository.findByGoesInPatch(true) // <3>
    // end::schemaless[]

    assertEquals(true, goesInPatch)
    assertEquals(4L, found.get("legs"))
    assertEquals(List("Dino"), inPatch.map(_.name))

  @Test
  def testDynamicRelationships(): Unit =
    // tag::dynamicRelationships[]
    val dino = Pet("Dino")
    dino.related.put("PLAYS_WITH", util.List.of(Pet("Hoppy"))) // <1>
    petRepository.save(dino) // <2>

    val found = petRepository.findById("Dino").orElseThrow()
    val playsWith = found.related.get("PLAYS_WITH") // <3>
    // end::dynamicRelationships[]

    assertEquals(List("Hoppy"), playsWith.asScala.map(_.asInstanceOf[Pet].name).toList)
