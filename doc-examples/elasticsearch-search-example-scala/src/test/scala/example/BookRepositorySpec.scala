package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test, TestInstance}

import scala.compiletime.uninitialized

@MicronautTest(transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS) // TestPropertyProvider needs one instance per class
class BookRepositorySpec extends ElasticsearchTestPropertyProvider:

  @Inject
  var bookRepository: BookRepository = uninitialized

  @Inject
  var bookService: BookService = uninitialized

  @Inject
  var reactiveBookRepository: ReactiveBookRepository = uninitialized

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
    assertEquals(2, bookRepository.findByTitleSearchPrefix("coff").size)

  @Test
  def reactiveSearch(): Unit =
    assertEquals(2, reactiveBookRepository.searchBySearch("coffee").block().totalHits)
    assertEquals(
      java.util.List.of("The Coffee Roaster"),
      reactiveBookRepository.findByTitleSearch("roaster").map(_.title).collectList().block()
    )
    assertEquals(3L, reactiveBookRepository.count().block())
    assertEquals(2, reactiveBookRepository.search("coffee").block().totalHits)
    assertEquals(2L, reactiveBookRepository.countHits("coffee").block())

  @Test
  def searchOptions(): Unit =
    assertEquals(List("The Coffee Roaster"), bookService.titlesLike("roastr"))

  @Test
  def nativeQuery(): Unit =
    val results = bookRepository.titleMatchesBy("coffee", "Roast")
    assertEquals(1, results.results.size)
    assertEquals("The Coffee Roaster", results.results.get(0).entity.title)
