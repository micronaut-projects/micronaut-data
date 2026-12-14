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
package io.micronaut.data.graph.model.query.builder;

import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.jpa.criteria.ExpressionType;
import io.micronaut.data.model.jpa.criteria.impl.expression.ClassExpressionType;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.schema.sql.SqlColumnMapping;
import io.micronaut.data.model.schema.sql.SqlDbType;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The fragments of SQL that {@link OracleGraphQueryBuilder} writes into its queries: literals, aliases, function
 * names, JSON paths and types.
 *
 * @author graemerocher
 * @since 5.3.0
 */
final class OracleSqlFragments {

    private static final Pattern FUNCTION_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*){0,2}");
    private static final DateTimeFormatter TIMESTAMP_LITERAL = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSSSS", Locale.ENGLISH);
    private static final DateTimeFormatter TIMESTAMP_TZ_LITERAL = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSSSS xxx", Locale.ENGLISH);

    private OracleSqlFragments() {
    }

    /**
     * The JSON path of a top-level key as a string literal. The key is quoted, so a dot reads a key
     * with a dot in its name rather than a nested object, and a space or an apostrophe is not path
     * syntax. A double quote or a backslash would need a JSON escape inside a string literal, so such a
     * name is rejected.
     *
     * @param name The key
     * @return The path literal
     */
    static String jsonPath(String name) {
        if (name.indexOf('"') >= 0 || name.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("Schemaless property [" + name + "] cannot be read from an Oracle property graph: "
                + "its name holds a double quote or a backslash, which a JSON path would need to escape");
        }
        return "'$.\"" + name.replace("'", "''") + "\"'";
    }

    /**
     * The RETURNING clause that reads a JSON value as the SQL type of the expression, so numbers
     * compare as numbers rather than as strings. Other types are read as the default string.
     *
     * @param type The type of the expression
     * @return The clause, or an empty string
     */
    static String jsonReturning(@Nullable Class<?> type) {
        if (type == null) {
            return "";
        }
        Class<?> wrapper = ReflectionUtils.getWrapperType(type);
        if (Number.class.isAssignableFrom(wrapper)) {
            return " RETURNING NUMBER";
        }
        if (wrapper == Boolean.class) {
            return " RETURNING BOOLEAN";
        }
        if (wrapper == LocalDate.class) {
            return " RETURNING DATE";
        }
        if (wrapper == LocalDateTime.class) {
            return " RETURNING TIMESTAMP";
        }
        if (wrapper == OffsetDateTime.class || wrapper == ZonedDateTime.class || wrapper == Instant.class) {
            return " RETURNING TIMESTAMP WITH TIME ZONE";
        }
        return "";
    }

    /**
     * The Oracle type of a CAST, as Micronaut Data JDBC writes it.
     */
    static String castType(@Nullable ExpressionType<?> type) {
        if (!(type instanceof ClassExpressionType<?> classType)) {
            throw new IllegalArgumentException("CAST needs a Java type: " + type);
        }
        DataType dataType = DataType.forType(ReflectionUtils.getWrapperType(classType.getJavaType()));
        return switch (dataType) {
            // Oracle needs the length of a string
            case STRING -> "VARCHAR2(4000)";
            case CHARACTER -> "CHAR(1)";
            case BIGDECIMAL, BOOLEAN, BYTE, DATE, DOUBLE, DURATION, FLOAT, INTEGER, LONG, PERIOD, SHORT, TIME, TIMESTAMP, UUID ->
                new SqlColumnMapping("cast", dataType, SqlDbType.BLOB).getSqlType(Dialect.ORACLE).trim();
            // CAST has no large object, JSON or array target
            default -> throw new IllegalArgumentException("CAST has no Oracle type for " + classType.getJavaType().getName());
        };
    }

    /**
     * The name of a function, which is written into the query as it is: a name, optionally qualified by its package and
     * schema.
     */
    static String functionName(String name) {
        if (!FUNCTION_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Function name [" + name + "] is not a plain identifier: a name needs a letter followed by letters, digits or underscores, "
                + "optionally qualified by a package and a schema");
        }
        return name;
    }

    static String alias(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    static String literal(@Nullable Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Number) {
            return value.toString();
        }
        if (value instanceof Boolean b) {
            return b ? "TRUE" : "FALSE";
        }
        if (value instanceof Enum<?> e) {
            return "'" + e.name().replace("'", "''") + "'";
        }
        String temporal = temporalLiteral(value);
        if (temporal != null) {
            return temporal;
        }
        return "'" + value.toString().replace("'", "''") + "'";
    }

    /**
     * Oracle reads a string compared with a DATE or TIMESTAMP in the format of the session (ORA-01861), so dates and
     * timestamps are written as typed literals.
     */
    static @Nullable String temporalLiteral(Object value) {
        if (value instanceof LocalDate date) {
            return "DATE '" + date + "'";
        }
        String timestamp;
        if (value instanceof LocalDateTime dateTime) {
            timestamp = TIMESTAMP_LITERAL.format(dateTime);
        } else if (value instanceof OffsetDateTime || value instanceof ZonedDateTime) {
            timestamp = TIMESTAMP_TZ_LITERAL.format((TemporalAccessor) value);
        } else if (value instanceof Instant instant) {
            timestamp = TIMESTAMP_TZ_LITERAL.format(instant.atOffset(ZoneOffset.UTC));
        } else {
            return null;
        }
        return "TIMESTAMP '" + timestamp + "'";
    }
}
