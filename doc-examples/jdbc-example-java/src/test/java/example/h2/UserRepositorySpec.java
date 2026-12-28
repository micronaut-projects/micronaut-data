package example.h2;

import example.User;
import example.UserRepository;
import example.UserRepositoryWithWhere;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@MicronautTest
class UserRepositorySpec extends example.UserRepositorySpec {

    @Test
    void testWhereOfTheMethod(UserRepository userRepository, UserRepositoryWithWhere userRepositoryWithWhere) {
        User joe = new User("Joe");
        userRepository.saveAll(List.of(new User("Fred"), joe));
        userRepository.deleteById(joe.getId());

        List<User> disabled = userRepositoryWithWhere.findAll();
        assertEquals(1, disabled.size());
        assertEquals("Joe", disabled.get(0).getUserName());
    }
}
