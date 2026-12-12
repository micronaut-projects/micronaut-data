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
package io.micronaut.data.model.query.builder.sql

import io.micronaut.context.ApplicationContext
import spock.lang.Specification
import spock.lang.Unroll

class PostgresSequenceReferenceExpressionResolverSpec extends Specification {

    @Unroll
    void 'the sequence reference of schema #schema and #sequenceName with #properties is rendered from the resolved names as #reference'() {
        given:
        def context = ApplicationContext.run(properties)
        def placeholders = context.environment.placeholderResolver

        when:
        def rendered = SqlSchemaUtils.postgresSequenceReference(schema, sequenceName, true)
        def literal = SqlSchemaUtils.postgresSequenceReferenceLiteral(schema, sequenceName, true)

        then:"The reference waits for the placeholders, then is decided on the resolved names, like the names without placeholders"
        rendered.startsWith('${micronaut.data.postgres-sequence-reference.')
        placeholders.resolveRequiredPlaceholders(rendered) == reference
        placeholders.resolveRequiredPlaceholders(literal) == reference.replace("'", "''")
        reference == SqlSchemaUtils.renderPostgresSequenceReference(
                placeholders.resolveRequiredPlaceholders(schema ?: ''),
                new SqlSequenceName(placeholders.resolveRequiredPlaceholders(sequenceName.name()), sequenceName.explicitRef()), true)

        cleanup:
        context?.close()

        where:
        schema  | sequenceName                                   | properties                         || reference
        'app'   | SqlSequenceName.of('${id.sequence}', 'item')   | ['id.sequence': 'item_seq']        || '"app".item_seq'
        'app'   | SqlSequenceName.of('${id.sequence}', 'item')   | ['id.sequence': 'shared.item_seq'] || 'shared.item_seq'
        'app'   | SqlSequenceName.of('${id.sequence}', 'item')   | ['id.sequence': "it's_seq"]        || '"app".it\'s_seq'
        null    | SqlSequenceName.of(null, '${table}')           | ['table': 'Orders']                || 'Orders_seq'
        null    | SqlSequenceName.of(null, '${table}')           | ['table': 'order.items']           || '"order.items_seq"'
        '${s}'  | SqlSequenceName.of(null, 'orders')             | ['s': 'Shop']                      || '"Shop".orders_seq'
    }

    void 'names without placeholders are rendered directly'() {
        expect:
        SqlSchemaUtils.postgresSequenceReference('app', SqlSequenceName.of('item_seq', 't'), true) == '"app".item_seq'
        SqlSchemaUtils.postgresSequenceReferenceLiteral(null, SqlSequenceName.of("it's", 't'), true) == "it''s"
    }

    void 'other expressions are not resolved'() {
        expect:
        !new PostgresSequenceReferenceExpressionResolver().resolve(null, null, 'random.int', String).isPresent()
    }

    @Unroll
    void 'an expression with the prefix that is not an encoded reference (#suffix) is not resolved'() {
        expect:"No failure, the expression is left to the configuration"
        !new PostgresSequenceReferenceExpressionResolver().resolve(null, null, 'micronaut.data.postgres-sequence-reference.' + suffix, String).isPresent()

        where:
        suffix << [
                'custom.name',                                                             // not Base64
                Base64.urlEncoder.withoutPadding().encodeToString('only-one'.bytes),       // one argument
                Base64.urlEncoder.withoutPadding().encodeToString("zz\u0000s\u0000n".bytes) // unknown flags
        ]
    }

    void 'a configured property with the prefix of the references resolves to its value'() {
        given:
        def context = ApplicationContext.run(['micronaut.data.postgres-sequence-reference.custom.name': 'configured'])

        expect:
        context.environment.placeholderResolver.resolveRequiredPlaceholders('${micronaut.data.postgres-sequence-reference.custom.name}') == 'configured'

        cleanup:
        context.close()
    }
}
