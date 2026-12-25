import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Student } from "./Student";
import { StudentRepository } from "./StudentRepository";

@MicronautTest({ transactional: false })
export class StudentRepositorySpec {
    @Inject studentRepository!: StudentRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.studentRepository.deleteAll();
    }

    @Test
    async testTheVersionIsChecked(): Promise<void> {
        const { id, version } = await this.studentRepository.save(new Student("Denis"));
        await this.studentRepository.updateName(id!, version!, "Frank");
        const student = (await this.studentRepository.findById(id!)).orElseThrow();
        Assertions.assertEquals("Frank", student.name);
        Assertions.assertNotEquals(version, student.version);

        let failure: unknown = null;
        try {
            await this.studentRepository.updateName(id!, version!, "Too late");
        } catch (e) {
            failure = e;
        }
        Assertions.assertTrue(String(failure).includes("OptimisticLockException"), String(failure));

        await this.studentRepository.remove(id!, student.version!);
        Assertions.assertEquals(0, await this.studentRepository.count());
    }
}
