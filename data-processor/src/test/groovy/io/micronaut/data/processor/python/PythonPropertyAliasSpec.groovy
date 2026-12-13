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
package io.micronaut.data.processor.python

import io.micronaut.python.annotation.processing.test.AbstractPythonTypeElementSpec

import static io.micronaut.data.processor.visitors.TestUtils.getDataInterceptor
import static io.micronaut.data.processor.visitors.TestUtils.getParameterBindingIndexes
import static io.micronaut.data.processor.visitors.TestUtils.getParameterPropertyPaths
import static io.micronaut.data.processor.visitors.TestUtils.getQuery

class PythonPropertyAliasSpec extends AbstractPythonTypeElementSpec {

    void "Python aggregate alias does not resolve to an embedded property path"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", '''
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Embeddable, Id, MappedEntity, Relation
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@Embeddable
@dataclass
class Limits:
    property0: int

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    age: int
    maxPython: Annotated[Limits, Relation(Relation.Kind.EMBEDDED)]

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def findMaxAgeByCode(self, code: str) -> int: ...
    @abstractmethod
    def find_max_age_by_code(self, code: str) -> int: ...
''')
        def camelMethod = definition.executableMethods.find { it.methodName == "findMaxAgeByCode" }
        def snakeMethod = definition.executableMethods.find { it.methodName == "find_max_age_by_code" }

        expect:
        camelMethod != null
        snakeMethod != null
        getQuery(snakeMethod) == getQuery(camelMethod)
        getQuery(snakeMethod).startsWith('SELECT MAX(item_.`age`) ')
        getQuery(snakeMethod).endsWith('WHERE (item_.`code` = ?)')
        getParameterPropertyPaths(snakeMethod) == ["code"] as String[]
        getParameterBindingIndexes(snakeMethod) == ["0"] as String[]
        getDataInterceptor(snakeMethod) == getDataInterceptor(camelMethod)
    }

    void "Python descriptive #snake retains the update filter and bindings of #camel"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    first_name: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def ${camel}(self, value: str, first_name: str) -> int: ...
    @abstractmethod
    def ${snake}(self, value: str, first_name: str) -> int: ...
""")
        def camelMethod = definition.executableMethods.find { it.methodName == camel }
        def snakeMethod = definition.executableMethods.find { it.methodName == snake }

        expect:
        camelMethod != null
        snakeMethod != null
        getQuery(snakeMethod) == getQuery(camelMethod)
        getQuery(snakeMethod) == 'UPDATE `item` SET `first_name`=? WHERE (`code` = ?)'
        getParameterPropertyPaths(snakeMethod) == ["first_name", "code"] as String[]
        getParameterBindingIndexes(snakeMethod) == ["1", "0"] as String[]
        getDataInterceptor(snakeMethod) == getDataInterceptor(camelMethod)

        where:
        camel             | snake
        "updateItemByCode" | "update_item_by_code"
        "modifyItemByCode" | "modify_item_by_code"
    }

    void "Python update header keeps the by filter beside a native #field property"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    status: str
    ${field}: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def ${prefix}_status_by_code(self, code: str, status: str) -> int: ...
    @abstractmethod
    def ${prefix}__${field}_by_id(self, id: int, ${field}: str) -> int: ...
""")
        def filtered = definition.executableMethods.find { it.methodName == "${prefix}_status_by_code" }
        def literal = definition.executableMethods.find { it.methodName == "${prefix}__${field}_by_id" }

        expect:
        getQuery(filtered) == 'UPDATE `item` SET `status`=? WHERE (`code` = ?)'
        getParameterPropertyPaths(filtered) == ["status", "code"] as String[]
        getParameterBindingIndexes(filtered) == ["1", "0"] as String[]
        getQuery(literal) == "UPDATE `item` SET `${field}`=? WHERE (`id` = ?)"

        where:
        prefix   | field
        "update" | "status_by_code"
        "modify" | "status_by_code"
        "update" | "status_by"
        "modify" | "status_by"
    }

    void "Python generated alias stays distinct from a native property after a restriction suffix"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    pythonProperty0Like: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_by_code_like(self, code: str) -> list[Item]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_by_code_like" }

        expect:
        getQuery(method).endsWith('WHERE (item_.`code` LIKE ?)')
        getParameterPropertyPaths(method) == ["code"] as String[]
    }

    void "Python generated alias stays distinct from an embedded property path after a restriction suffix"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Embeddable, Id, MappedEntity, Relation
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@Embeddable
@dataclass
class Details:
    property0Like: str

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    python: Annotated[Details, Relation(Relation.Kind.EMBEDDED)]

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_by_code_like(self, code: str) -> list[Item]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_by_code_like" }

        expect:
        getQuery(method).endsWith('WHERE (item_.`code` LIKE ?)')
        getParameterPropertyPaths(method) == ["code"] as String[]
    }

    void "Python explicit traversal falls back to a native double underscore property"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    tracking__code: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_by_tracking__code(self, code: str) -> list[Item]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_by_tracking__code" }

        expect:
        getQuery(method).endsWith('WHERE (item_.`tracking_code` = ?)')
        getParameterPropertyPaths(method) == ["tracking__code"] as String[]
    }

    void "Python explicit traversal prefers the association over a native double underscore property"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity, Relation
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("tracking")
@dataclass
class Tracking:
    id: Annotated[int, Id]
    code: str

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    tracking: Annotated[Tracking, Relation(Relation.Kind.MANY_TO_ONE)]
    tracking__code: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_by_tracking__code(self, code: str) -> list[Item]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_by_tracking__code" }

        expect:
        getParameterPropertyPaths(method) == ["tracking.code"] as String[]
    }

    void "Python explicit traversal keeps an association with a trailing underscore"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity, Relation
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("category")
@dataclass
class Category:
    id: Annotated[int, Id]
    name: str

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    class_: Annotated[Category, Relation(Relation.Kind.MANY_TO_ONE)]

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_by_class___name(self, name: str) -> list[Item]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_by_class___name" }

        expect:
        getParameterPropertyPaths(method) == ["class_.name"] as String[]
    }

    void "Python exact numeric limit stays structural beside a native #field property"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    ${field}: int

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_${field}_by_code(self, code: str) -> list[Item]: ...
    @abstractmethod
    def find__${field}_by_code(self, code: str) -> list[int]: ...
""")
        def limited = definition.executableMethods.find { it.methodName == "find_${field}_by_code" }
        def literal = definition.executableMethods.find { it.methodName == "find__${field}_by_code" }

        expect:
        getQuery(limited).endsWith("WHERE (item_.`code` = ?) LIMIT ${limit}")
        getParameterPropertyPaths(limited) == ["code"] as String[]
        getQuery(literal) == "SELECT item_.`${field}` FROM `item` item_ WHERE (item_.`code` = ?)"

        where:
        field    | limit
        "top3"    | 3
        "first3"  | 3
        "top_3"   | 3
        "first_3" | 3
        "first"   | 1
    }

    void "Python update header keeps a filter property that starts with a clause keyword"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    status: str
    status_by: str
    for_update_flag: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def update_status_by_for_update_flag(self, for_update_flag: str, status: str) -> int: ...
""")
        def method = definition.executableMethods.find { it.methodName == "update_status_by_for_update_flag" }

        expect:
        getQuery(method) == 'UPDATE `item` SET `status`=? WHERE (`for_update_flag` = ?)'
        getParameterPropertyPaths(method) == ["status", "for_update_flag"] as String[]
        getParameterBindingIndexes(method) == ["1", "0"] as String[]
    }

    void "Python distinct header projects a native by property followed by another projection"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    created_by: str
    age: int

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_distinct_created_by_and_age_by_code(self, code: str) -> list[Item]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_distinct_created_by_and_age_by_code" }

        expect:
        getQuery(method) == 'SELECT DISTINCT item_.`created_by`,item_.`age` FROM `item` item_ WHERE (item_.`code` = ?)'
        getParameterPropertyPaths(method) == ["code"] as String[]
    }

    void "Python update header does not take a projection list after a native by property"() {
        when:
        buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    status: str
    status_by: str
    code: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def update_status_by_and_code(self, code: str, status: str) -> int: ...
""")

        then:
        def exception = thrown(RuntimeException)
        exception.message.contains("Unsupported Python snake_case derived query 'update_status_by_and_code'")
    }

    void "Python distinct header projects a native by property before a filter beside a by field"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    created_by: str
    by: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_distinct_created_by_by_code(self, code: str) -> list[str]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_distinct_created_by_by_code" }

        expect:
        getQuery(method) == 'SELECT DISTINCT item_.`created_by` FROM `item` item_ WHERE (item_.`code` = ?)'
        getParameterPropertyPaths(method) == ["code"] as String[]
    }

    void "Python update header keeps a for_update filter property after a native by property"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    status: str
    status_by: str
    for_update: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def update_status_by_for_update(self, for_update: str, status: str) -> int: ...
""")
        def method = definition.executableMethods.find { it.methodName == "update_status_by_for_update" }

        expect:
        getQuery(method) == 'UPDATE `item` SET `status`=? WHERE (`for_update` = ?)'
        getParameterPropertyPaths(method) == ["status", "for_update"] as String[]
        getParameterBindingIndexes(method) == ["1", "0"] as String[]
    }

    void "Python distinct header projects a native by property before a standalone ids filter beside a by field"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    created_by: str
    by: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_distinct_created_by_by_ids(self, ids: list[int]) -> list[str]: ...
    @abstractmethod
    def find_distinct_created_by_by_ids__and_code(self, ids: list[int], code: str) -> list[str]: ...
""")
        def method = definition.executableMethods.find { it.methodName == "find_distinct_created_by_by_ids" }
        def separated = definition.executableMethods.find { it.methodName == "find_distinct_created_by_by_ids__and_code" }

        expect:
        getQuery(method) == 'SELECT DISTINCT item_.`created_by` FROM `item` item_ WHERE (item_.`id` IN (?))'
        getQuery(separated) == 'SELECT DISTINCT item_.`created_by` FROM `item` item_ WHERE (item_.`id` IN (?) AND item_.`code` = ?)'
    }

    void "Python update header keeps a filter property that starts with a standalone restriction after by"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    status: str
    status_by: str
    by_ids_flag: str

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def update_status_by_by_ids_flag(self, by_ids_flag: str, status: str) -> int: ...
""")
        def method = definition.executableMethods.find { it.methodName == "update_status_by_by_ids_flag" }

        expect:
        getQuery(method) == 'UPDATE `item` SET `status`=? WHERE (`by_ids_flag` = ?)'
        getParameterPropertyPaths(method) == ["status", "by_ids_flag"] as String[]
        getParameterBindingIndexes(method) == ["1", "0"] as String[]
    }

    void "Python update header keeps an embedded filter path that ends in a clause keyword after a standalone restriction"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Embeddable, Id, MappedEntity, Relation
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@Embeddable
@dataclass
class Ordering:
    sort_by: str
    returning_label: str
    returning_status_text: str
    returning_status_and_id: str
    and_status_text: str
    and_status_like_like: str

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    status: str
    status_by: str
    by_ids: Annotated[Ordering, Relation(Relation.Kind.EMBEDDED)]

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def update_status_by_by_ids__sort_by(self, value: str, status: str) -> int: ...
    @abstractmethod
    def update_status_by_by_ids__returning_label(self, value: str, status: str) -> int: ...
    @abstractmethod
    def update_status_by_by_ids__returning_status_text(self, value: str, status: str) -> int: ...
    @abstractmethod
    def update_status_by_by_ids__returning_status_and_id(self, value: str, status: str) -> int: ...
    @abstractmethod
    def update_status_by_by_ids__and_status_text(self, value: str, status: str) -> int: ...
    @abstractmethod
    def update_status_by_by_ids__and_status_like_like(self, value: str, status: str) -> int: ...
""")
        def method = definition.executableMethods.find { it.methodName == "update_status_by_by_ids__sort_by" }
        def returning = definition.executableMethods.find { it.methodName == "update_status_by_by_ids__returning_label" }
        def partial = definition.executableMethods.find { it.methodName == "update_status_by_by_ids__returning_status_text" }
        def joined = definition.executableMethods.find { it.methodName == "update_status_by_by_ids__returning_status_and_id" }
        def connected = definition.executableMethods.find { it.methodName == "update_status_by_by_ids__and_status_text" }
        def suffixed = definition.executableMethods.find { it.methodName == "update_status_by_by_ids__and_status_like_like" }

        expect:
        getQuery(method) == 'UPDATE `item` SET `status`=? WHERE (`sort_by` = ?)'
        getParameterPropertyPaths(method) == ["status", "by_ids.sort_by"] as String[]
        getQuery(returning) == 'UPDATE `item` SET `status`=? WHERE (`returning_label` = ?)'
        getParameterPropertyPaths(returning) == ["status", "by_ids.returning_label"] as String[]
        getQuery(partial) == 'UPDATE `item` SET `status`=? WHERE (`returning_status_text` = ?)'
        getParameterPropertyPaths(partial) == ["status", "by_ids.returning_status_text"] as String[]
        getQuery(joined) == 'UPDATE `item` SET `status`=? WHERE (`returning_status_and_id` = ?)'
        getParameterPropertyPaths(joined) == ["status", "by_ids.returning_status_and_id"] as String[]
        getQuery(connected) == 'UPDATE `item` SET `status`=? WHERE (`and_status_text` = ?)'
        getParameterPropertyPaths(connected) == ["status", "by_ids.and_status_text"] as String[]
        getQuery(suffixed) == 'UPDATE `item` SET `status`=? WHERE (`and_status_like_like` = ?)'
        getParameterPropertyPaths(suffixed) == ["status", "by_ids.and_status_like_like"] as String[]
    }

    void "Python spaced numeric limit takes precedence over a shorter native #field property"() {
        given:
        def definition = buildBeanDefinition("python", "ItemRepository\$Intercepted", """
from abc import ABC, abstractmethod
from dataclasses import dataclass
from typing import Annotated
from micronaut.data.annotation import Id, MappedEntity
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.repository import GenericRepository

@MappedEntity("item")
@dataclass
class Item:
    id: Annotated[int, Id]
    code: str
    ${field}: int

@JdbcRepository(dialect="H2")
class ItemRepository(GenericRepository[Item, int], ABC):
    @abstractmethod
    def find_${field}_3_by_code(self, code: str) -> list[Item]: ...
    @abstractmethod
    def find_${field}3_by_code(self, code: str) -> list[Item]: ...
""")
        def spaced = definition.executableMethods.find { it.methodName == "find_${field}_3_by_code" }
        def joined = definition.executableMethods.find { it.methodName == "find_${field}3_by_code" }

        expect:
        getQuery(spaced).endsWith("WHERE (item_.`code` = ?) LIMIT 3")
        getQuery(joined).endsWith("WHERE (item_.`code` = ?) LIMIT 3")
        getParameterPropertyPaths(spaced) == ["code"] as String[]

        where:
        field << ["top", "first"]
    }
}
