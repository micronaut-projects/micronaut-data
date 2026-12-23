import { TransactionOperations } from "java:io.micronaut.transaction";
import { Singleton } from "java:jakarta.inject";
import { Connection } from "java:java.sql";
import { Manufacturer } from "./Manufacturer";
import { Product } from "./Product";
import { ProductRepository } from "./ProductRepository";

@Singleton
export class ProductManager {
    constructor(
        private readonly connection: Connection,
        private readonly transactionManager: TransactionOperations<Connection>, // <1>
        private readonly productRepository: ProductRepository
    ) {
    }

    save(name: string, manufacturer: Manufacturer): Promise<Product> {
        return this.transactionManager.executeWrite(status => { // <2>
            const ps = this.connection.prepareStatement("insert into product (name, manufacturer_id) values (?, ?)");
            try {
                ps.setString(1, name);
                ps.setLong(2, manufacturer.id!);
                ps.execute();
            } finally {
                ps.close();
            }
            return new Product(name, manufacturer);
        });
    }

    find(name: string): Promise<Product | null> {
        return this.transactionManager.executeRead(status => { // <3>
            const ps = status.getConnection().prepareStatement("select * from product p where p.name = ?");
            try {
                ps.setString(1, name);
                const rs = ps.executeQuery();
                return rs.next() ? new Product(rs.getString("name")!, null) : null;
            } finally {
                ps.close();
            }
        });
    }

    async saveUsingRepo(name: string, manufacturer: Manufacturer): Promise<Product> {
        return await this.transactionManager.executeWrite(async status => // <4>
            await this.productRepository.save(new Product(name, manufacturer)));
    }

    async findUsingRepo(name: string): Promise<Product | null> {
        return await this.transactionManager.executeRead(async status => // <5>
            await this.productRepository.findByName(name));
    }
}
