import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Country } from "./Country";
import { CountryRegion } from "./CountryRegion";
import { CountryRepository, ProjectRepository } from "./MappingRepositories";
import { Project } from "./Project";
import { ProjectId } from "./ProjectId";

@MicronautTest({ transactional: false })
export class MappingSpec {
    @Inject countryRepository!: CountryRepository;

    @Inject projectRepository!: ProjectRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.countryRepository.deleteAll();
        await this.projectRepository.deleteAll();
    }

    @Test
    async testRegionsOfACountry(): Promise<void> {
        const spain = new Country("Spain");
        spain.regions = [new CountryRegion("Asturias"), new CountryRegion("Galicia")];
        const { id } = await this.countryRepository.save(spain);

        const country = (await this.countryRepository.findById(id!)).orElseThrow();
        Assertions.assertEquals("Spain", country.name);
        Assertions.assertEquals("Asturias,Galicia", [...country.regions!].map(region => region.name).sort().join());
    }

    @Test
    async testCompositeId(): Promise<void> {
        await this.projectRepository.save(new Project(new ProjectId(1, 2), "Data"));
        Assertions.assertEquals("Data", (await this.projectRepository.findById(new ProjectId(1, 2))).orElseThrow().name);
        Assertions.assertTrue((await this.projectRepository.findById(new ProjectId(2, 1))).isEmpty());
    }
}
