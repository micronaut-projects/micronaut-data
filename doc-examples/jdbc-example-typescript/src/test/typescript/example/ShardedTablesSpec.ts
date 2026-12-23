import { PersistentEntity } from "java:io.micronaut.data.model";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Plan } from "./Plan";
import { Subscriber } from "./Subscriber";
import { Subscription } from "./Subscription";

// the builder is internal, so there are no typings of it
declare const Java: { type(name: string): any };
const SqlQueryBuilder = Java.type("io.micronaut.data.model.query.builder.sql.SqlQueryBuilder");

@MicronautTest({ startApplication: false })
export class ShardedTablesSpec {
    @Test
    testShardedTableFamily(): void {
        const builder = new SqlQueryBuilder(Dialect.ORACLE);
        const root = builder.buildCreateTableStatements(PersistentEntity.of(Subscriber))[0];
        Assertions.assertTrue(root.startsWith('CREATE SHARDED TABLE "SUBSCRIBER" ('), root);
        Assertions.assertTrue(root.endsWith(') PARTITION BY CONSISTENT HASH ("SUBSCRIBER_ID") PARTITIONS AUTO TABLESPACE SET TS_SUBSCRIBERS'), root);

        const child = builder.buildCreateTableStatements(PersistentEntity.of(Subscription))[0];
        Assertions.assertTrue(child.startsWith('CREATE SHARDED TABLE "SUBSCRIPTION" ('), child);
        Assertions.assertTrue(child.includes('PRIMARY KEY("SUBSCRIBER_ID","SUBSCRIPTION_NO")'), child);
        Assertions.assertTrue(child.endsWith(') PARENT "SUBSCRIBER" PARTITION BY CONSISTENT HASH ("SUBSCRIBER_ID") PARTITIONS AUTO TABLESPACE SET TS_SUBSCRIBERS'), child);
    }

    @Test
    testDuplicatedTable(): void {
        const sql = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(PersistentEntity.of(Plan))[0];
        Assertions.assertTrue(sql.startsWith('CREATE DUPLICATED TABLE "PLAN" ('), sql);
        Assertions.assertTrue(sql.endsWith(") TABLESPACE PLANS_TSP"), sql);
    }
}
