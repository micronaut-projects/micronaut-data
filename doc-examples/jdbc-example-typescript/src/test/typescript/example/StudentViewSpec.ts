import { PersistentEntity } from "java:io.micronaut.data.model";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { StudentClass } from "./StudentClass";
import { StudentView } from "./StudentView";
import { Teacher } from "./Teacher";

// the builder is internal, so there are no typings of it
declare const Java: { type(name: string): any };
const SqlQueryBuilder = Java.type("io.micronaut.data.model.query.builder.sql.SqlQueryBuilder");

@MicronautTest({ startApplication: false })
export class StudentViewSpec {
    @Test
    testViewColumnsExist(): void {
        const builder = new SqlQueryBuilder(Dialect.ORACLE);
        const view: string = builder.buildCreateTableStatements(PersistentEntity.of(StudentView))[0];
        Assertions.assertTrue(/STUDENT_ID/i.test(view), view);
        const classes: string = builder.buildCreateTableStatements(PersistentEntity.of(StudentClass)).join("\n");
        Assertions.assertTrue(classes.includes('"STUDENT_ID"'), classes);
        const teachers: string = builder.buildCreateTableStatements(PersistentEntity.of(Teacher)).join("\n");
        Assertions.assertTrue(teachers.includes('"NAME"'), teachers);
    }
}
