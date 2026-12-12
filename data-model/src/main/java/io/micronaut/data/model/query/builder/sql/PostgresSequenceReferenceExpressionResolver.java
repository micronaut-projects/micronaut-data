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
package io.micronaut.data.model.query.builder.sql;

import io.micronaut.context.env.DefaultPropertyPlaceholderResolver;
import io.micronaut.context.env.Environment;
import io.micronaut.context.env.PropertyExpressionResolver;
import io.micronaut.context.env.PropertyPlaceholderResolver;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.value.PropertyResolver;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Renders a PostgreSQL sequence reference whose names contain property placeholders when the placeholders are resolved.
 * <p>
 * The quoting of a derived sequence name and the qualification of an explicit {@code ref} depend on the values of the
 * placeholders, which are only known where the SQL is executed: the generated SQL of the repositories is rendered at
 * compile time. The SQL therefore contains this expression, {@code ${micronaut.data.postgres-sequence-reference.<encoded>}},
 * and the reference is rendered from the resolved names, with the same rule as the names without placeholders, see
 * {@link SqlSchemaUtils#postgresSequenceReference(String, SqlSequenceName, boolean)}, wherever the placeholders of the
 * SQL are resolved: in the inserts, in the schema creation and in the schema validation.
 *
 * @since 5.3.0
 */
@Internal
public final class PostgresSequenceReferenceExpressionResolver implements PropertyExpressionResolver {

    private static final String PREFIX = "micronaut.data.postgres-sequence-reference.";
    private static final String SEPARATOR = "\u0000";
    private static final char ESCAPE = 'e';
    private static final char EXPLICIT_REF = 'x';
    private static final char LITERAL = 'l';
    private static final Pattern FLAGS = Pattern.compile("e?x?l?");

    /**
     * Builds the placeholder rendering the reference when it is resolved.
     *
     * @param schema The schema of the table, can contain placeholders
     * @param sequenceName The sequence name, can contain placeholders
     * @param escape Whether the schema is quoted
     * @param literal Whether the reference is rendered in a string literal, its quotes are then doubled
     * @return The placeholder
     */
    static String placeholder(@Nullable String schema, SqlSequenceName sequenceName, boolean escape, boolean literal) {
        StringBuilder flags = new StringBuilder();
        if (escape) {
            flags.append(ESCAPE);
        }
        if (sequenceName.explicitRef()) {
            flags.append(EXPLICIT_REF);
        }
        if (literal) {
            flags.append(LITERAL);
        }
        String arguments = String.join(SEPARATOR, flags, schema == null ? "" : schema, sequenceName.name());
        // Base64 has none of the characters with a meaning in a placeholder (the default separator, the braces)
        return "${" + PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(arguments.getBytes(StandardCharsets.UTF_8)) + "}";
    }

    @Override
    public <T> Optional<T> resolve(PropertyResolver propertyResolver,
                                   ConversionService conversionService,
                                   String expression,
                                   Class<T> requiredType) {
        if (!expression.startsWith(PREFIX)) {
            return Optional.empty();
        }
        String[] arguments = decodeArguments(expression.substring(PREFIX.length()));
        if (arguments.length != 3 || !FLAGS.matcher(arguments[0]).matches()) {
            // Not a reference this resolver rendered, like a configured property with the same prefix
            return Optional.empty();
        }
        if (propertyResolver instanceof Environment environment) {
            return resolve(environment.getPlaceholderResolver(), conversionService, arguments, requiredType);
        }
        try (DefaultPropertyPlaceholderResolver placeholderResolver = new DefaultPropertyPlaceholderResolver(propertyResolver, conversionService)) {
            return resolve(placeholderResolver, conversionService, arguments, requiredType);
        } catch (Exception e) {
            // Only closing the resolver declares a checked exception
            if (e instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new ConfigurationException("Unable to close the placeholder resolver: " + e.getMessage(), e);
        }
    }

    /**
     * Renders the reference with the schema and the name, after resolving their placeholders.
     */
    private static <T> Optional<T> resolve(PropertyPlaceholderResolver placeholderResolver,
                                           ConversionService conversionService,
                                           String[] arguments,
                                           Class<T> requiredType) {
        String flags = arguments[0];
        String schema = placeholderResolver.resolveRequiredPlaceholders(arguments[1]);
        String name = placeholderResolver.resolveRequiredPlaceholders(arguments[2]);
        String reference = SqlSchemaUtils.renderPostgresSequenceReference(schema.isEmpty() ? null : schema,
            new SqlSequenceName(name, flags.indexOf(EXPLICIT_REF) >= 0), flags.indexOf(ESCAPE) >= 0);
        if (flags.indexOf(LITERAL) >= 0) {
            reference = reference.replace("'", "''");
        }
        return conversionService.convert(reference, requiredType);
    }

    /**
     * @return The flags, the schema and the name, or no arguments when the text is not an encoding of them
     */
    private static String[] decodeArguments(String encoded) {
        try {
            return new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8).split(SEPARATOR, 3);
        } catch (IllegalArgumentException _) {
            return new String[0];
        }
    }
}
