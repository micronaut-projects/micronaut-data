/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.runtime.operations.internal.sql

import spock.lang.Specification

class OracleReturningRowCountSpec extends Specification {

    void "adds the row count to #query"() {
        expect:
        OracleReturningRowCount.addTo(query) == query.strip().replace('INTO ?;', 'INTO ?; ? := SQL%ROWCOUNT;')

        where:
        query << [
            'BEGIN DELETE FROM T WHERE ID=? RETURNING A INTO ?; END;',
            ' begin DELETE FROM T RETURNING A INTO ?;\nend; ',
            """BEGIN UPDATE T SET A='a;'';b' RETURNING "B;" INTO ?; END;""",
            "BEGIN UPDATE T SET A='--;' RETURNING A INTO ?; END;",
            "BEGIN UPDATE T SET A='/*;' RETURNING A INTO ?; END;",
            "BEGIN UPDATE T SET A=q'[it's;]' RETURNING A INTO ?; END;",
            "BEGIN UPDATE T SET A=nQ'!it's;!' RETURNING A INTO ?; END;",
            "BEGIN UPDATE T SET A=q'\uD83C\uDF4Ait's;\uD83C\uDF4A' RETURNING A INTO ?; END;",
            "BEGIN DELETE /* it's; */ FROM T RETURNING A INTO ?; END;",
            "BEGIN DELETE -- it's;\nFROM T RETURNING A INTO ?; END;",
            "BEGIN DELETE FROM T RETURNING A INTO ?; /* it's; */ END;",
            "BEGIN DELETE FROM T RETURNING A INTO ?; -- it's;\nEND;"
        ]
    }

    void "does not count the rows of #query"() {
        expect:
        OracleReturningRowCount.addTo(query) == null

        where:
        query << [
            'DELETE FROM T RETURNING A INTO ?',
            'BEGIN DELETE FROM T RETURNING A INTO ?; COMMIT; END;',
            'BEGIN DELETE FROM T RETURNING A INTO ?; /* then */ COMMIT; END;',
            'BEGIN DELETE FROM T RETURNING A INTO ?; EXCEPTION WHEN OTHERS THEN NULL; END;',
            "BEGIN DELETE /* it's */ FROM T RETURNING A INTO ?; COMMIT; END;",
            "BEGIN DELETE -- it's\nFROM T RETURNING A INTO ?; COMMIT; END;",
            "BEGIN DELETE FROM T WHERE A=q'[it's]' RETURNING A INTO ?; COMMIT; END;",
            "BEGIN DELETE FROM T WHERE SEQ='A' RETURNING A INTO ?; COMMIT; END;",
            'BEGIN DELETE FROM T RETURNING A INTO ? -- ; END;',
            'BEGIN END;'
        ]
    }
}
