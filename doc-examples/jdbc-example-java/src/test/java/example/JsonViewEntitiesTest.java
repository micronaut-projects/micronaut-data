package example;

import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonViewEntitiesTest {

    @Test
    void testEntitiesHaveTheColumnsOfTheViews() {
        assertColumn("name", Student.class, "name");
        assertColumn("student_id", StudentClass.class, "studentId");
        assertColumn("name", Teacher.class, "name");
    }

    @Test
    void testTheViewHasItsFieldsAndItsJoin() {
        String sql = String.join("\n", new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(PersistentEntity.of(StudentView.class)));

        assertContains(sql, "'name': s.\"NAME\"");
        assertContains(sql, "'schedule': [SELECT JSON {'id': sc.\"ID\"} FROM \"TBL_STUDENT_CLASSES\" sc");
        assertContains(sql, "WHERE s.\"ID\"=sc.\"STUDENT_ID\"");
    }

    @Test
    void testAFieldOfAViewCanHaveAnotherNameThanTheColumn() {
        assertColumn("id", TeacherSubView.class, "teachID");
        assertColumn("name", TeacherSubView.class, "teacher");
    }

    private static void assertContains(String sql, String part) {
        assertTrue(sql.contains(part), sql);
    }

    private static void assertColumn(String column, Class<?> type, String property) {
        assertEquals(column, PersistentEntity.of(type).getPropertyByName(property).getPersistedName());
    }
}
