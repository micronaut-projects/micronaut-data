package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest(transactional = false)
class BookClientSpec @Inject() (bookClient: BookClient):

  @Test
  def testBookClient(): Unit =
    bookClient.save(Book("The Stand", 1000))
    bookClient.save(Book("The Shining", 600))
    bookClient.save(Book("It", 800))
    bookClient.save(Book("The Institute", 700))

    assertEquals(3, bookClient.findByTitleLike("The%", 0, 10, null).getContent.size)
    assertEquals(2, bookClient.findByTitleLike("The%", 0, 2, "title, asc").getContent.size)
