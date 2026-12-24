package example;

import io.micronaut.data.model.PersistentEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JsonViewEntitiesTest {

    @Test
    void testEntitiesHaveTheColumnsOfTheViews() {
        assertColumn("name", Student.class, "name");
        assertColumn("student_id", StudentClass.class, "studentId");
        assertColumn("name", Teacher.class, "name");
    }

    private static void assertColumn(String column, Class<?> type, String property) {
        assertEquals(column, PersistentEntity.of(type).getPropertyByName(property).getPersistedName());
    }
}
