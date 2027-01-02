package example;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import jakarta.inject.Inject;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class ProductRepositorySpec {

    @Inject ProductRepository productRepository;
    @Inject ProductManager productManager;
    @Inject ManufacturerRepository manufacturerRepository;

    @BeforeAll
    void setupTest() {
        if(productRepository != null) {
            productRepository.deleteAll();
        }
        if(manufacturerRepository != null) {
            manufacturerRepository.deleteAll();
            Manufacturer apple = manufacturerRepository.save("Apple");
            if(productRepository != null) {
                productRepository.saveAll(Arrays.asList(
                    new Product(
                        "MacBook",
                        apple
                    ),
                    new Product(
                        "iPhone",
                        apple
                    )
                ));
            }
        }
    }

    @Test
    void testJoinSpec() {
        List<Product> list = productRepository.list();
        Assertions.assertTrue(
                list.stream().allMatch( p ->
                    p.getManufacturer().getName().equals("Apple")
                )
        );
    }

    @Test
    void testEntityGraph() {
        List<Product> list = productRepository.findAll();
        Assertions.assertFalse(list.isEmpty());
        Assertions.assertTrue(list.stream().allMatch(p -> p.getManufacturer().getName().equals("Apple")));
    }

    @Test
    void testAsync() throws Exception {
        // tag::async[]
        long total = productRepository.findByNameContains("o")
                .thenCompose(product -> productRepository.countByManufacturerName(product.getManufacturer().getName()))
                .get(1000, TimeUnit.SECONDS);

        Assertions.assertEquals(
                2,
                total
        );
        // end::async[]
    }

    @Test
    void testReactive() {
        // tag::reactive[]
        long total = productRepository.queryByNameContains("o")
                .flatMap(product -> productRepository.countDistinctByManufacturerName(product.getManufacturer().getName())
                                        .toMaybe())
                .defaultIfEmpty(0L)
                .blockingGet();

        Assertions.assertEquals(
                2,
                total
        );
        // end::reactive[]
    }

    @Test
    void testProgrammaticTransactions() {
        Manufacturer apple = manufacturerRepository.save("Apple");
        final Product watch = productManager.save("Watch", apple);

        Assertions.assertEquals(
                watch.getName(),
                productManager.find("Watch").getName()
        );
    }

    @Test
    void testFindCaseInsensitive() {
        long totalCaseInsensitive = productRepository.findByName("macbook", true, false).size();
        long totalCaseSensitive = productRepository.findByName("macbook", false, false).size();

        Assertions.assertEquals(
                1,
                totalCaseInsensitive
        );
        Assertions.assertEquals(
                0,
                totalCaseSensitive
        );
    }
}
