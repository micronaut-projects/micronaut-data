import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { ManufacturerRepository } from "./ManufacturerRepository";
import { ProductManager } from "./ProductManager";
import { ProductRepository } from "./ProductRepository";

@MicronautTest
export class ProductManagerSpec {
    @Inject productManager!: ProductManager;

    @Inject productRepository!: ProductRepository;

    @Inject manufacturerRepository!: ManufacturerRepository;

    @BeforeEach
    async setupTest(): Promise<void> {
        await this.productRepository.deleteAll();
        await this.manufacturerRepository.deleteAll();
    }

    @Test
    async testProductManager(): Promise<void> {
        const apple = await this.manufacturerRepository.save("Apple");
        await this.productManager.save("VR", apple);
        const product = await this.productManager.find("VR");
        Assertions.assertEquals("VR", product!.name);
    }

    @Test
    async testProductManagerUsingRepo(): Promise<void> {
        const apple = await this.manufacturerRepository.save("Apple");
        await this.productManager.saveUsingRepo("VR", apple);
        const product = await this.productManager.findUsingRepo("VR");
        Assertions.assertEquals("VR", product!.name);
        Assertions.assertNull(await this.productManager.findUsingRepo("PC"));
    }
}
