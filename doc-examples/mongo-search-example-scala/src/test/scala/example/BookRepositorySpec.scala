package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test}

@MicronautTest(transactional = false)
class BookRepositorySpec(bookRepository: BookRepository, bookService: BookService):

  @BeforeEach
  def setup(): Unit =
    bookRepository.deleteAll()
    bookRepository.saveAll(java.util.List.of(
      Book("Cooking with Coffee", "Recipes and desserts made with coffee beans", "Bean"),
      Book("Baking Bread", "Sourdough and yeast breads for the home baker", "Dough"),
      Book("The Coffee Roaster", "Roasting coffee at home, from green beans to espresso", "Roast")
    ))

  @Test
  def searchOrdersByRelevance(): Unit =
    val results = bookRepository.search("coffee")
    assertEquals(2, results.totalHits)
    assertTrue(results.results.get(0).score.value >= results.results.get(1).score.value)
    assertEquals(2, bookRepository.countHits("coffee"))
    assertEquals(List("Baking Bread"), bookService.titlesMatching("bread OR sourdough"))
    assertEquals(1, bookRepository.search("coffee -desserts").totalHits)

  @Test
  def derivedSearchFinders(): Unit =
    assertEquals(1, bookRepository.findByTitleSearch("roaster").size)
    assertEquals("The Coffee Roaster", bookRepository.searchByTitleSearchAll("coffee roaster").results.get(0).entity.title)
    assertEquals(1, bookRepository.findByDescriptionSearchPhrase("coffee beans").size)
    assertEquals(0, bookRepository.findByDescriptionSearchPhrase("beans coffee").size)
    assertEquals(1, bookRepository.findBySearchAndAuthor("coffee", "Bean").size)
