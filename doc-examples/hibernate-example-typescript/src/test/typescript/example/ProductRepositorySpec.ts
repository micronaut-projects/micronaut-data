import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Product } from "./Product";
import { ProductRepository } from "./ProductRepository";
import { SingletonManufacturerRepository } from "./SingletonManufacturerRepository";
import { Manufacturer } from "./Manufacturer";

// The reactive queries run in transactions of their own, which do not see what the transaction of a test wrote
@MicronautTest({ transactional: false })
export class ProductRepositorySpec {
    @Inject productRepository!: ProductRepository;

    @Inject manufacturerRepository!: SingletonManufacturerRepository;

    @BeforeEach
    async setupTest(): Promise<void> {
        await this.productRepository.deleteAll();
        await this.manufacturerRepository.deleteAll();
        const apple = await this.manufacturerRepository.save(new Manufacturer("Apple"));
        await this.productRepository.saveAll([
            new Product("MacBook", apple),
            new Product("iPhone", apple)
        ]);
    }

    @Test
    async testAsync(): Promise<void> {
        // tag::async[]
        const product = await this.productRepository.findByNameContains("o");
        const total = await this.productRepository.countByManufacturerName(product!.manufacturer!.name);
        Assertions.assertEquals(2, total);
        // end::async[]
    }

    @Test
    async testReactive(): Promise<void> {
        // tag::reactive[]
        const totals: number[] = [];
        for await (const product of this.productRepository.queryByNameContains("o")) {
            totals.push(await this.productRepository.countDistinctByManufacturerName(product.manufacturer!.name));
        }
        Assertions.assertEquals("2,2", totals.join());
        // end::reactive[]
    }
}
