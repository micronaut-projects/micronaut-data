package example

import io.micronaut.data.jdbc.mapper.GeneratedRowMappers
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * KAPT runs the Java annotation processors against the Java stubs of these Kotlin entities; the row mapper
 * generation is for Java entities only and leaves them to the runtime mappers.
 */
class GeneratedRowMapperAbsenceTest {

    @Test
    fun `no row mapper is generated for a Kotlin entity compiled through KAPT`() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("example.Manufacturer\$JdbcRowMapper")
        }
        assertNull(GeneratedRowMappers.find(Manufacturer::class.java))
        assertNull(GeneratedRowMappers.find(Author::class.java))
    }
}
