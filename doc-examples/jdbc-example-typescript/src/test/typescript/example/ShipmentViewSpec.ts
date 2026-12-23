import { PersistentEntity } from "java:io.micronaut.data.model";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ShipmentView } from "./ShipmentView";

// the builder is internal, so there are no typings of it
declare const Java: { type(name: string): any };
const SqlQueryBuilder = Java.type("io.micronaut.data.model.query.builder.sql.SqlQueryBuilder");

@MicronautTest({ startApplication: false })
export class ShipmentViewSpec {
    @Test
    testDualityViewDefinition(): void {
        const sql = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(PersistentEntity.of(ShipmentView))[0];
        Assertions.assertTrue(sql.startsWith('CREATE OR REPLACE JSON RELATIONAL DUALITY VIEW "EU_SHIPMENT_VIEW" AS SELECT JSON {'), sql);
        Assertions.assertTrue(sql.includes(`'trackingCode': sh."TRACKING_CODE" WITH NOUPDATE`), sql);
        Assertions.assertTrue(sql.includes("'cost': GENERATED USING PATH '$.weight * $.rate'"), sql);
        Assertions.assertTrue(sql.includes("'label': GENERATED USING (UPPER(sh.reference))"), sql);
        Assertions.assertTrue(sql.includes(`'weight': sh."WEIGHT" HIDDEN, 'rate': sh."RATE" HIDDEN}`), sql);
        Assertions.assertTrue(sql.endsWith("WHERE sh.country IN ('FR', 'DE', 'IT') WITH CHECK OPTION"), sql);
    }
}
