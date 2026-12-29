package example

import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows}
import org.junit.jupiter.api.{AfterEach, Test}

@MicronautTest
class StudentRepositorySpec @Inject() (studentRepository: StudentRepository, projectRepository: ProjectRepository):

  @AfterEach
  def cleanup(): Unit =
    studentRepository.deleteAll()
    projectRepository.deleteAll()

  @Test
  def testOptimisticLocking(): Unit =
    val student = studentRepository.save(Student(name = "Denis"))
    studentRepository.update(student.id, student.version, "Josh")
    assertEquals("Josh", studentRepository.findById(student.id).orElseThrow().name)

    assertThrows(classOf[OptimisticLockException], () => studentRepository.update(student.id, student.version, "Fred"))

  @Test
  def testCompositeId(): Unit =
    val project = projectRepository.save(Project(ProjectId(1, 2), "Micronaut"))
    assertEquals(project, projectRepository.findById(ProjectId(1, 2)).orElseThrow())
