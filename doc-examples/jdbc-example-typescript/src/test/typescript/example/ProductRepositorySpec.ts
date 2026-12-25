import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { ManufacturerRepository } from "./ManufacturerRepository";
import { Product } from "./Product";
import { ProductRepository } from "./ProductRepository";

@MicronautTest
export class ProductRepositorySpec {
    @Inject productRepository!: ProductRepository;

    @Inject manufacturerRepository!: ManufacturerRepository;

    @BeforeEach
    async setupTest(): Promise<void> {
        await this.productRepository.deleteAll();
        await this.manufacturerRepository.deleteAll();
        const apple = await this.manufacturerRepository.save("Apple");
        await this.productRepository.saveAll([
            new Product("MacBook", apple),
            new Product("iPhone", apple)
        ]);
    }

    @Test
    async testJoinSpec(): Promise<void> {
        const products = await this.productRepository.list();
        Assertions.assertEquals("Apple,Apple", products.map(product => product.manufacturer!.name).join());
    }

    @Test
    async testNativeJoin(): Promise<void> {
        const products = await this.productRepository.searchProducts("MacBook%");
        Assertions.assertEquals("Apple", products.map(product => product.manufacturer!.name).join());
    }
}
