package example;

import io.micronaut.data.model.Page;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@MicronautTest(transactional = false)
class BookControllerThreadTest {

    private final AtomicReference<String> repositoryThread = new AtomicReference<>();

    @Inject
    @Client("/")
    HttpClient client;

    @Test
    void testRepositoryIsNotCalledOnTheEventLoop() {
        client.toBlocking().exchange("/books");

        String thread = repositoryThread.get();
        assertNotNull(thread);
        assertFalse(thread.contains("eventLoop"), "The repository was called on " + thread);
    }

    @MockBean(PagedBookRepository.class)
    PagedBookRepository repository() {
        return (PagedBookRepository) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PagedBookRepository.class},
            (proxy, method, args) -> {
                if (method.getName().equals("list")) {
                    repositoryThread.set(Thread.currentThread().getName());
                    return Page.empty();
                }
                return method.invoke(repositoryThread, args); // Only the methods of Object, such as hashCode
            });
    }
}
