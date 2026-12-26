package example

import io.micronaut.test.extensions.spock.annotation.MicronautTest
import spock.lang.Shared
import spock.lang.Specification

import jakarta.inject.Inject
import java.util.concurrent.TimeUnit

@MicronautTest(transactional = false, rollback = false)
class ProductRepositorySpec extends Specification {

    @Inject
    @Shared
    ProductRepository productRepository

    @Inject
    @Shared
    ManufacturerRepository manufacturerRepository

    void setupSpec() {
        productRepository.deleteAll()
        manufacturerRepository.deleteAll()
        Manufacturer apple = manufacturerRepository.save("Apple")
        productRepository.saveAll(Arrays.asList(
                new Product(name: "MacBook",
                            manufacturer: apple),
                new Product(name: "iPhone",
                        manufacturer: apple)
        ))
    }

    void "test join spec"() {
        given:
        List<Product> list = productRepository.list()

        expect:
        list.every { p ->
            p.manufacturer.name == "Apple"
        }
    }

    void "test entity graph"() {
        when:
        List<Product> list = productRepository.findAll()

        then:
        !list.empty
        list.every { it.manufacturer.name == "Apple" }
    }

    void "test async"() throws Exception {
        // tag::async[]
        when:"A result is retrieved using async composition"
        long total = productRepository.findByNameContains("o")
                .thenCompose { product -> productRepository.countByManufacturerName(product.manufacturer.name) }
                .get(1000, TimeUnit.SECONDS)

        then:"the result is correct"
        total == 2
        // end::async[]
    }

    void "test reactive"(){
        // tag::reactive[]
        when:"A result is retrieved with reactive composition"
        long total = productRepository.queryByNameContains("o")
                .flatMap { product -> productRepository.countDistinctByManufacturerName(product.manufacturer.name).toMaybe() }
                .defaultIfEmpty(0L)
                .blockingGet()

        then:"The result is correct"
        total == 2
        // end::reactive[]
    }

    void "test find case-insensitive"() {
        when:
        long totalCaseInsensitive = productRepository.findByName("macbook", true, false).size();
        long totalCaseSensitive = productRepository.findByName("macbook", false, false).size();

        then:
        totalCaseInsensitive == 1
        totalCaseSensitive == 0
    }
}
