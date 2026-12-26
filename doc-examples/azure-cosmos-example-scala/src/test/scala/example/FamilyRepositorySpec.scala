package example

import com.azure.cosmos.models.PartitionKey
import example.FamilyRepository.{childrenArrayContainsGender, tagsContain}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertNotNull, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test, TestInstance}

import java.util
import scala.compiletime.uninitialized
import scala.jdk.CollectionConverters.*

@MicronautTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FamilyRepositorySpec extends CosmosEmulator:

  @Inject
  var familyRepository: FamilyRepository = uninitialized

  private def andersen = Family(
    "AndersenFamily", "Andersen", Address("WA", "King", "Seattle"),
    util.List.of(Child("Henriette Thaulow", "female", 5, util.List.of(Pet("Sadik", PetType.CAT), Pet("Leo", PetType.DOG)))),
    tags = Array("tag1", "customtag")
  )

  private def wakefield = Family(
    "WakefieldFamily", "Wakefield", Address("NY", "Manhattan", "NY"),
    util.List.of(Child("Merriam", "female", 6), Child("Luke", "male", 8, util.List.of(Pet("Robbie", PetType.HAMSTER))))
  )

  @BeforeEach
  def setup(): Unit =
    familyRepository.deleteAll()
    familyRepository.insertAll(util.List.of(andersen, wakefield))

  @Test
  def testRelations(): Unit =
    val found = familyRepository.findById(andersen.id).orElseThrow()
    assertEquals(andersen.address, found.address)
    assertEquals(andersen.children, found.children)
    assertNotNull(found.documentVersion)

    assertEquals(List(andersen.id), familyRepository.findByChildrenPetsType(PetType.CAT).map(_.id))
    assertEquals(List("Luke"), familyRepository.findChildrenByChildrenPetsGivenName("Robbie").map(_.firstName))
    assertEquals(List(andersen.id), familyRepository.findByAddressStateAndAddressCityOrderByAddressCity("WA", "Seattle").map(_.id))

    familyRepository.updateByAddressCounty("Manhattan", true, null)
    assertTrue(familyRepository.findById(wakefield.id).orElseThrow().registered)

  @Test
  def testArrayContains(): Unit =
    assertEquals(List(andersen.id), familyRepository.findByTagsArrayContains("customtag").map(_.id))
    assertEquals(List(andersen.id), familyRepository.findAll(tagsContain("customtag")).asScala.map(_.id).toList)
    assertEquals(List(wakefield.id), familyRepository.childrenArrayContainsGender(util.Map.entry("gender", "male")).map(_.id))
    assertEquals(2, familyRepository.findAll(childrenArrayContainsGender(GenderAware("female"))).size)

  @Test
  def testPartitionKey(): Unit =
    val key = PartitionKey(andersen.lastName)
    assertFalse(familyRepository.queryById(andersen.id, key).orElseThrow().registered)

    familyRepository.updateRegistered(andersen.id, true, key)
    assertTrue(familyRepository.queryById(andersen.id, key).orElseThrow().registered)

    familyRepository.deleteById(andersen.id, key)
    familyRepository.deleteByLastName(wakefield.lastName, PartitionKey(wakefield.lastName))
    assertEquals(0, familyRepository.count())
