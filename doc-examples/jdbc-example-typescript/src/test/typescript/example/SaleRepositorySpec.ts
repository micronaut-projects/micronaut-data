import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ManufacturerRepository } from "./ManufacturerRepository";
import { Product } from "./Product";
import { ProductRepository } from "./ProductRepository";
import { Quantity } from "./Quantity";
import { Sale } from "./Sale";
import { SaleRepository } from "./SaleRepository";

@MicronautTest
export class SaleRepositorySpec {
    @Inject productRepository!: ProductRepository;

    @Inject saleRepository!: SaleRepository;

    @Inject manufacturerRepository!: ManufacturerRepository;

    @Test
    async testReadWriteCustomType(): Promise<void> {
        const apple = await this.manufacturerRepository.save("Apple");
        const macBook = await this.productRepository.save(new Product("MacBook", apple));

        let sale = await this.saleRepository.save(new Sale(macBook, new Quantity(1)));
        Assertions.assertNotNull(sale.id);
        Assertions.assertEquals(1, sale.quantity.amount);

        sale = (await this.saleRepository.findById(sale.id!)).orElseThrow();
        Assertions.assertEquals(1, sale.quantity.amount);
        Assertions.assertEquals("Apple", sale.product.manufacturer!.name);
        Assertions.assertNotNull(await this.saleRepository.findByQuantity(sale.quantity));
    }
}
