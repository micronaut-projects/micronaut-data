import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { ManufacturerRepository } from "./ManufacturerRepository";
import { Product } from "./Product";
import { ProductRepository } from "./ProductRepository";
import { Quantity } from "./Quantity";
import { Sale } from "./Sale";
import { SaleRepository } from "./SaleRepository";

@MicronautTest({ transactional: false })
export class ProductRepositorySpec {
    @Inject productRepository!: ProductRepository;

    @Inject manufacturerRepository!: ManufacturerRepository;

    @Inject saleRepository!: SaleRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.saleRepository.deleteAll();
        await this.productRepository.deleteAll();
        await this.manufacturerRepository.deleteAll();
    }

    @Test
    async testJoin(): Promise<void> {
        const apple = await this.manufacturerRepository.save("Apple");
        await this.productRepository.saveAll([new Product("MacBook", apple), new Product("iPhone", apple)]);

        const products = await this.productRepository.list();
        Assertions.assertEquals("Apple,Apple", products.map(product => product.manufacturer!.name).join());
    }

    @Test
    async testReadWriteCustomType(): Promise<void> {
        const apple = await this.manufacturerRepository.save("Apple");
        const macBook = await this.productRepository.save(new Product("MacBook", apple));
        const saved = await this.saleRepository.save(new Sale(macBook, new Quantity(3)));

        const sale = (await this.saleRepository.findById(saved.id!)).orElseThrow();
        Assertions.assertEquals(3, sale.quantity.amount);
        Assertions.assertEquals("Apple", sale.product.manufacturer!.name);
        Assertions.assertNotNull(await this.saleRepository.findByQuantity(new Quantity(3)));
        Assertions.assertNull(await this.saleRepository.findByQuantity(new Quantity(4)));
    }
}
