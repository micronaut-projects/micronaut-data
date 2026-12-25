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
package io.micronaut.data.jdbc.mapper;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.reflect.exception.InstantiationException;
import io.micronaut.core.type.Argument;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.NonUniqueResultException;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.runtime.convert.DatabaseConversionContextFactory;
import io.micronaut.data.runtime.mapper.ResultReader;
import io.micronaut.data.runtime.mapper.sql.SqlJsonColumnReader;
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper;
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper.PushingMapper;
import io.micronaut.data.runtime.mapper.sql.SqlTypeMapper;
import org.jspecify.annotations.Nullable;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.BIG_DECIMAL;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.BOOLEAN;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.BYTE;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.BYTES;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.CHARACTER;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.DATE;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.DOUBLE;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.FLOAT;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.INTEGER;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.LONG;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.SHORT;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.STRING;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.TIME;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.TIMESTAMP;
import static io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan.UUID_VALUE;

/**
 * Maps the rows of a {@link ResultSet} onto a flat entity by reading every column with the typed getter of its
 * data type by ordinal and setting the property through the compile time bean introspection.
 *
 * <p>The values are the ones {@link SqlResultEntityTypeMapper} produces: a column is read with the getter
 * {@code readDynamic} uses for its data type, a SQL NULL is {@code null} whatever the property type (so a
 * primitive property keeps its initial value, and a non-null constructor argument fails), and a value that is not
 * of the property type goes through the conversion service, including any converter registered for it. What is
 * saved is the per-column dispatch, boxing and mapping context of the general mapper, and the conversion of every
 * property whose type is what its getter returns.</p>
 *
 * <p>The rows are read the way the general mapper reads them too: {@link #readOneMapper()} and
 * {@link #readManyMapper()} invoke the post load listener once every row is read, so a {@code findOne} that is
 * rejected for returning two rows invokes no listener, and the many mapper skips a row the entity cannot be read
 * from (an embeddable none of whose required values the row holds), while {@link #map} reports it, as the general
 * mapper's {@code map} does.</p>
 *
 * <p>The column ordinals are resolved once from the first row, so an instance belongs to one query execution and
 * is not thread safe, like the general mapper. A result set that cannot resolve a column's ordinal by its name is
 * read by the general mapper instead, whose reader falls back to the named getters. The plan that decides what to
 * read is shared between executions, see {@link FlatEntityMappingPlan}.</p>
 *
 * <p>When the plan holds a {@link GeneratedRowMapper}, the row is read by that generated class instead, with the
 * ordinals resolved here the same way; the values are the same.</p>
 *
 * @param <R> The entity type
 * @since 5.3.0
 */
@Internal
public final class FlatEntityResultSetMapper<R> implements SqlTypeMapper<ResultSet, R> {

    private final FlatEntityMappingPlan<R> plan;
    private final BeanIntrospection<R> introspection;
    private final BeanProperty<R, Object>[] properties;
    private final RuntimePersistentProperty<R>[] persistentProperties;
    private final byte[] kinds;
    private final boolean[] conversions;
    private final int[] constructorArgumentIndexes;
    private final boolean[] requiredConstructorArguments;
    private final int constructorArgumentCount;
    /**
     * The columns of the identity and the version that are constructor arguments and have a setter: the general
     * mapper sets both again after construction, so an entity whose constructor does not keep them still holds
     * the stored values.
     */
    private final int identityColumn;
    private final int versionColumn;
    private final boolean embeddable;
    @Nullable
    private final GeneratedRowMapper<R> generatedMapper;
    @Nullable
    private final GeneratedRowMapperContext generatedContext;
    private final ConversionService conversionService;
    @Nullable
    private final BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener;
    private final Supplier<SqlResultEntityTypeMapper<ResultSet, R>> generalMapper;
    @Nullable
    private SqlResultEntityTypeMapper<ResultSet, R> resolvedGeneralMapper;
    /**
     * The ordinals of the plan's columns in {@link #resolvedResultSet}.
     */
    private int[] ordinals = new int[0];
    @Nullable
    private ResultSet resolvedResultSet;
    /**
     * Whether {@link #resolvedResultSet} is read by the general mapper, because an ordinal could not be resolved.
     */
    private boolean delegated;

    /**
     * @param plan              The plan
     * @param conversionService The conversion service, for the values a getter doesn't return in the property type
     * @param loadListener      The listener invoked with every mapped entity, for the post load events
     * @param generalMapper     Supplies the general mapper for the operations this mapper does not perform, and
     *                          for a result set whose column ordinals cannot be resolved
     */
    public FlatEntityResultSetMapper(FlatEntityMappingPlan<R> plan,
                                     ConversionService conversionService,
                                     @Nullable BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener,
                                     Supplier<SqlResultEntityTypeMapper<ResultSet, R>> generalMapper) {
        this(plan, conversionService, loadListener, generalMapper, null, null, null);
    }

    /**
     * @param plan                     The plan
     * @param conversionService        The conversion service, for the values a getter doesn't return in the property type
     * @param loadListener             The listener invoked with every mapped entity, for the post load events
     * @param generalMapper            Supplies the general mapper for the operations this mapper does not perform, and
     *                                 for a result set whose column ordinals cannot be resolved
     * @param conversionContextFactory The factory of the conversion contexts the attribute converters of a generated
     *                                 mapper's columns receive, or {@code null} for plain ones
     * @param jsonColumnReader         The JSON column reader of the query for the JSON columns of a generated mapper, or
     *                                 {@code null} to read them as strings
     * @param resultReader             The result reader the JSON column reader reads with
     */
    public FlatEntityResultSetMapper(FlatEntityMappingPlan<R> plan,
                                     ConversionService conversionService,
                                     @Nullable BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener,
                                     Supplier<SqlResultEntityTypeMapper<ResultSet, R>> generalMapper,
                                     @Nullable DatabaseConversionContextFactory conversionContextFactory,
                                     @Nullable SqlJsonColumnReader<ResultSet> jsonColumnReader,
                                     @Nullable ResultReader<ResultSet, String> resultReader) {
        this.plan = plan;
        this.generatedMapper = plan.getGeneratedMapper();
        this.generatedContext = generatedMapper == null ? null : plan.createContext(conversionService, conversionContextFactory, jsonColumnReader, resultReader);
        this.introspection = plan.getIntrospection();
        this.properties = plan.getProperties();
        this.persistentProperties = plan.getPersistentProperties();
        this.kinds = plan.getKinds();
        this.conversions = plan.getConversions();
        this.constructorArgumentIndexes = plan.getConstructorArgumentIndexes();
        this.requiredConstructorArguments = plan.getRequiredConstructorArguments();
        this.constructorArgumentCount = plan.getConstructorArgumentCount();
        this.identityColumn = plan.getIdentityColumn();
        this.versionColumn = plan.getVersionColumn();
        this.embeddable = plan.isEmbeddable();
        this.conversionService = conversionService;
        this.loadListener = loadListener;
        this.generalMapper = generalMapper;
    }

    /**
     * @return The plan
     */
    public FlatEntityMappingPlan<R> getPlan() {
        return plan;
    }

    @Override
    public ConversionService getConversionService() {
        return conversionService;
    }

    @Override
    public boolean hasNext(ResultSet resultSet) {
        try {
            return resultSet.next();
        } catch (SQLException e) {
            throw new DataAccessException("Error calling next on SQL result set: " + e.getMessage(), e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>A row the entity cannot be read from is an error, as it is for the general mapper's {@code map}, so that
     * a stream of entities never carries {@code null}.</p>
     */
    @Override
    public R map(ResultSet rs, Class<R> type) throws DataAccessException {
        R entity = readEntity(rs);
        if (entity == null) {
            throw new DataAccessException("Unable to map result to entity of type [" + introspection.getBeanType() + "]. Missing result data.");
        }
        return entity;
    }

    /**
     * Reads the entity of the current row and invokes the post load listener on it.
     *
     * @param rs The result set
     * @return The entity, or {@code null} for an embeddable whose required constructor argument is NULL
     */
    @Nullable
    public R readEntity(ResultSet rs) {
        if (!resolve(rs)) {
            return getGeneralMapper().readEntityOrNull(rs);
        }
        R entity = readRow(rs);
        return entity == null ? null : postLoad(entity);
    }

    /**
     * @return A mapper of the single entity of a result set, which invokes the post load listener when the result
     * is asked for, so that a caller rejecting a second row invokes none, like the general mapper's
     */
    public PushingMapper<ResultSet, R> readOneMapper() {
        return new PushingMapper<>() {
            @Nullable
            private PushingMapper<ResultSet, R> delegate;
            @Nullable
            private R entity;
            private boolean read;

            @Override
            public void processRow(ResultSet row) {
                if (delegate == null && !read && !resolve(row)) {
                    delegate = getGeneralMapper().readOneMapper();
                }
                if (delegate != null) {
                    delegate.processRow(row);
                } else if (read) {
                    throw new NonUniqueResultException();
                } else {
                    entity = readRow(row);
                    read = true;
                }
            }

            @Nullable
            @Override
            public R getResult() {
                if (delegate != null) {
                    return delegate.getResult();
                }
                return entity == null ? null : postLoad(entity);
            }
        };
    }

    /**
     * @return A mapper of every entity of a result set, which skips a row the entity cannot be read from and
     * invokes the post load listener on each entity when the result is asked for, like the general mapper's
     */
    public PushingMapper<ResultSet, List<R>> readManyMapper() {
        return new ManyMapper();
    }

    /**
     * Invokes the post load listener on each entity read, in place.
     */
    private void postLoadAll(List<R> entities) {
        if (loadListener == null) {
            return;
        }
        for (ListIterator<R> iterator = entities.listIterator(); iterator.hasNext(); ) {
            R entity = iterator.next();
            R loaded = postLoad(entity);
            if (loaded != entity) {
                iterator.set(loaded);
            }
        }
    }

    /**
     * Reads the entity of the current row without invoking the post load listener. The ordinals must be resolved.
     */
    @Nullable
    private R readRow(ResultSet rs) {
        return generatedMapper != null ? readGenerated(rs, generatedMapper) : readFlatRow(rs);
    }

    @SuppressWarnings("unchecked")
    private R readGenerated(ResultSet rs, GeneratedRowMapper<R> mapper) {
        try {
            return (R) mapper.map(rs, ordinals, Objects.requireNonNull(generatedContext));
        } catch (SQLException e) {
            throw new DataAccessException("Error reading entity [" + plan.getEntity().getName() + "] from result set: " + e.getMessage(), e);
        }
    }

    /**
     * Reads the entity column by column: instantiated, then every property that is not a constructor argument set
     * when its column is not NULL.
     */
    @Nullable
    private R readFlatRow(ResultSet rs) {
        R entity;
        @Nullable Object @Nullable [] arguments = null;
        try {
            if (constructorArgumentCount == 0) {
                entity = introspection.instantiate();
            } else {
                arguments = readArguments(rs);
                if (arguments == null) {
                    return null;
                }
                entity = introspection.instantiate(arguments);
            }
        } catch (InstantiationException e) {
            throw new DataAccessException("Error instantiating entity [" + plan.getEntity().getName() + "]: " + e.getMessage(), e);
        }
        // The identity first, then the version, then the rest, as the general mapper applies them: an identity
        // setter may reset the version
        entity = applyKeyed(rs, entity, identityColumn, arguments);
        entity = applyKeyed(rs, entity, versionColumn, arguments);
        for (int i = 0; i < kinds.length; i++) {
            if (constructorArgumentIndexes[i] >= 0 || i == identityColumn || i == versionColumn) {
                continue;
            }
            Object value = read(rs, ordinals[i], kinds[i], i);
            if (value != null) {
                properties[i].set(entity, value);
            }
        }
        return entity;
    }

    /**
     * Applies the stored identity or version to the entity, as the general mapper does: through the setter, or for
     * a read-only property through {@code withValue} (a wither or a copy), which yields a new instance; the bean
     * property decides whether the instance can be reused, so a constructor normalizing the value to an equal but
     * distinct one still yields the stored one.
     *
     * @param rs        The result set
     * @param entity    The entity
     * @param column    The column of the identity or the version, or {@code -1}
     * @param arguments The constructor arguments, when the entity was built with some
     * @return The entity holding the value
     */
    private R applyKeyed(ResultSet rs, R entity, int column, @Nullable Object @Nullable [] arguments) {
        if (column < 0) {
            return entity;
        }
        int argumentIndex = constructorArgumentIndexes[column];
        Object value = argumentIndex >= 0 ? Objects.requireNonNull(arguments)[argumentIndex] : read(rs, ordinals[column], kinds[column], column);
        if (value == null) {
            return entity;
        }
        BeanProperty<R, Object> property = properties[column];
        if (!property.isReadOnly()) {
            property.set(entity, value);
            return entity;
        }
        return property.withValue(entity, value);
    }

    @SuppressWarnings("unchecked")
    private R postLoad(R entity) {
        if (loadListener == null) {
            return entity;
        }
        return (R) loadListener.apply((RuntimePersistentEntity<Object>) plan.getEntity(), entity);
    }

    /**
     * Reads the columns of the constructor arguments. A required argument that is NULL is an error, except for an
     * embeddable, which the general mapper reads as {@code null} then (an embedded projection of a row without the
     * value).
     *
     * @return The arguments, or {@code null} for an embeddable without a required value
     */
    private @Nullable Object @Nullable [] readArguments(ResultSet rs) {
        @Nullable Object[] arguments = new Object[constructorArgumentCount];
        for (int i = 0; i < kinds.length; i++) {
            int argumentIndex = constructorArgumentIndexes[i];
            if (argumentIndex < 0) {
                continue;
            }
            Object value = read(rs, ordinals[i], kinds[i], i);
            if (value == null && requiredConstructorArguments[argumentIndex]) {
                if (embeddable) {
                    return null;
                }
                throw new DataAccessException("Null value read for non-null constructor argument [" + persistentProperties[i].getName() + "] of type: " + plan.getEntity().getName());
            }
            arguments[argumentIndex] = value;
        }
        return arguments;
    }

    /**
     * Reads a column with the typed getter of its kind. A SQL NULL is {@code null}: the getters returning a
     * primitive are followed by {@link ResultSet#wasNull()} when they return zero, which is when the column can be
     * NULL. The value is converted when the plan found the getter's type is not the property type.
     */
    @Nullable
    private Object read(ResultSet rs, int ordinal, byte kind, int property) {
        Object value;
        try {
            value = switch (kind) {
                case STRING -> rs.getString(ordinal);
                case LONG -> readLong(rs, ordinal);
                case INTEGER -> readInt(rs, ordinal);
                case SHORT -> readShort(rs, ordinal);
                case BYTE -> readByte(rs, ordinal);
                case DOUBLE -> readDouble(rs, ordinal);
                case FLOAT -> readFloat(rs, ordinal);
                case BOOLEAN -> readBoolean(rs, ordinal);
                case BIG_DECIMAL -> rs.getBigDecimal(ordinal);
                case BYTES -> rs.getBytes(ordinal);
                case TIMESTAMP -> rs.getTimestamp(ordinal);
                case DATE -> rs.getDate(ordinal);
                case TIME -> rs.getTime(ordinal);
                case CHARACTER -> readChar(rs, ordinal);
                case UUID_VALUE -> readUuid(rs, ordinal);
                default -> throw new IllegalStateException("Unknown read kind " + kind);
            };
        } catch (SQLException e) {
            throw new DataAccessException("Error reading object for name [" + plan.getColumnNames()[property] + "] from result set: " + e.getMessage(), e);
        }
        if (value != null && conversions[property]) {
            return convert(value, persistentProperties[property].getArgument());
        }
        return value;
    }

    @Nullable
    private static Long readLong(ResultSet rs, int ordinal) throws SQLException {
        long v = rs.getLong(ordinal);
        return v == 0 && rs.wasNull() ? null : v;
    }

    @Nullable
    private static Integer readInt(ResultSet rs, int ordinal) throws SQLException {
        int v = rs.getInt(ordinal);
        return v == 0 && rs.wasNull() ? null : v;
    }

    @Nullable
    private static Short readShort(ResultSet rs, int ordinal) throws SQLException {
        short v = rs.getShort(ordinal);
        return v == 0 && rs.wasNull() ? null : v;
    }

    @Nullable
    private static Byte readByte(ResultSet rs, int ordinal) throws SQLException {
        byte v = rs.getByte(ordinal);
        return v == 0 && rs.wasNull() ? null : v;
    }

    @Nullable
    private static Double readDouble(ResultSet rs, int ordinal) throws SQLException {
        double v = rs.getDouble(ordinal);
        return v == 0 && rs.wasNull() ? null : v;
    }

    @Nullable
    private static Float readFloat(ResultSet rs, int ordinal) throws SQLException {
        float v = rs.getFloat(ordinal);
        return v == 0 && rs.wasNull() ? null : v;
    }

    @Nullable
    private static Boolean readBoolean(ResultSet rs, int ordinal) throws SQLException {
        boolean v = rs.getBoolean(ordinal);
        return (!v && rs.wasNull()) ? null : v;
    }

    /**
     * The first character of the column, or the zero character of an empty string, the way
     * {@link ColumnIndexResultSetReader#readChar} reads it.
     */
    @Nullable
    private static Character readChar(ResultSet rs, int ordinal) throws SQLException {
        String v = rs.getString(ordinal);
        if (v == null) {
            return null;
        }
        return v.isEmpty() ? (char) 0 : v.charAt(0);
    }

    /**
     * A UUID the way {@link ColumnIndexResultSetReader#getRequiredValue} reads one: through
     * {@link ResultSet#getObject(int, Class)}, or {@link ResultSet#getObject(int)} and a conversion to UUID when
     * the driver cannot return the type. The property's own conversion, for a property of another type, follows
     * in {@link #read} once the value is a UUID.
     */
    @Nullable
    private UUID readUuid(ResultSet rs, int ordinal) throws SQLException {
        Object v;
        try {
            v = rs.getObject(ordinal, UUID.class);
        } catch (SQLException | ClassCastException _) {
            v = rs.getObject(ordinal);
        }
        if (v == null || v instanceof UUID) {
            return (UUID) v;
        }
        return convert(v, Argument.of(UUID.class));
    }

    /**
     * Converts a value the getter did not return in the property type, the way the general mapper converts every
     * value whose type doesn't match, through the conversion service and whatever converters are registered with it.
     */
    private <T> T convert(Object v, Argument<T> argument) {
        T converted = conversionService.convert(v, argument).orElse(null);
        if (converted == null) {
            throw new DataAccessException("Cannot convert type [" + v.getClass() + "] with value [" + v + "] to target type: " + argument + ". Consider defining a TypeConverter bean to handle this case.");
        }
        return converted;
    }

    /**
     * Resolves the ordinals of the plan's columns in the result set, once per result set.
     *
     * @return Whether the result set is read here; {@code false} when an ordinal could not be resolved, in which
     * case the general mapper reads it, through the named getters its reader falls back to, and reports a column
     * the result set does not hold at all
     */
    @SuppressWarnings("ReferenceEquality")
    private boolean resolve(ResultSet rs) {
        if (rs == resolvedResultSet) {
            return !delegated;
        }
        String[] columnNames = plan.getColumnNames();
        int[] resolved = new int[columnNames.length];
        boolean failed = false;
        for (int i = 0; i < columnNames.length && !failed; i++) {
            try {
                resolved[i] = rs.findColumn(columnNames[i]);
            } catch (SQLException e) {
                failed = true;
            }
        }
        this.ordinals = resolved;
        this.resolvedResultSet = rs;
        this.delegated = failed;
        return !failed;
    }

    @Nullable
    @Override
    public Object read(ResultSet resultSet, String name) {
        return getGeneralMapper().read(resultSet, name);
    }

    @Nullable
    @Override
    public Object read(ResultSet resultSet, Argument<?> argument) {
        return getGeneralMapper().read(resultSet, argument);
    }

    private SqlResultEntityTypeMapper<ResultSet, R> getGeneralMapper() {
        if (resolvedGeneralMapper == null) {
            resolvedGeneralMapper = generalMapper.get();
        }
        return resolvedGeneralMapper;
    }

    /**
     * The mapper {@link #readManyMapper()} returns: it resolves the ordinals on the first row and hands every row
     * to the general mapper when the entity cannot be read from the result set.
     */
    private final class ManyMapper implements PushingMapper<ResultSet, List<R>> {
        @Nullable
        private PushingMapper<ResultSet, List<R>> delegate;
        private final List<R> entities = new ArrayList<>(20);
        private boolean read;

        @Override
        public void processRow(ResultSet row) {
            if (delegate == null && !read && !resolve(row)) {
                delegate = getGeneralMapper().readManyMapper();
            }
            read = true;
            if (delegate != null) {
                delegate.processRow(row);
                return;
            }
            R entity = readRow(row);
            if (entity != null) {
                entities.add(entity);
            }
        }

        @Override
        public List<R> getResult() {
            if (delegate != null) {
                List<R> result = delegate.getResult();
                return result == null ? List.of() : result;
            }
            postLoadAll(entities);
            return entities;
        }
    }
}
