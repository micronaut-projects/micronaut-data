/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.runtime.operations.internal.sql;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.ApplicationContextProvider;
import io.micronaut.context.BeanContext;
import io.micronaut.context.env.PropertyPlaceholderResolver;
import io.micronaut.core.annotation.AnnotationClassValue;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.beans.exceptions.IntrospectionException;
import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.AutoPopulated;
import io.micronaut.data.annotation.DataAnnotationUtils;
import io.micronaut.data.annotation.EntityRepresentation;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.Projection;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.vector.search.ScoringFunction;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.BeanPropertyWithAnnotationMetadata;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.QueryResultInfo;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.model.runtime.convert.vector.VectorTypeConverter;
import io.micronaut.data.operations.HintsCapableRepository;
import io.micronaut.data.runtime.config.DataSettings;
import io.micronaut.data.runtime.convert.DatabaseConversionContextFactory;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.mapper.QueryStatement;
import io.micronaut.data.runtime.mapper.ResultReader;
import io.micronaut.data.runtime.mapper.sql.JsonQueryResultMapper;
import io.micronaut.data.runtime.mapper.sql.SqlJsonColumnReader;
import io.micronaut.data.runtime.mapper.sql.SqlJsonValueMapper;
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper;
import io.micronaut.data.runtime.mapper.sql.SqlTypeMapper;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.vector.search.SearchResults;
import io.micronaut.data.runtime.mapper.sql.SearchResultsMapper;
import io.micronaut.data.runtime.operations.internal.AbstractRepositoryOperations;
import io.micronaut.data.runtime.query.MethodContextAwareStoredQueryDecorator;
import io.micronaut.data.runtime.query.PreparedQueryDecorator;
import io.micronaut.data.runtime.query.internal.DelegateStoredQuery;
import io.micronaut.data.runtime.query.internal.BasicStoredQuery;
import io.micronaut.data.runtime.query.internal.QueryResultStoredQuery;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.annotation.AnnotationMetadataHierarchy;
import io.micronaut.inject.annotation.MutableAnnotationMetadata;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.json.JsonMapper;
import jakarta.persistence.Tuple;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static io.micronaut.data.model.runtime.StoredQuery.OperationType;

/**
 * Abstract SQL repository implementation not specifically bound to JDBC.
 *
 * @param <RS>  The result set type
 * @param <PS>  The prepared statement type
 * @param <Exc> The exception type
 * @author graemerocher
 * @author Denis Stepanov
 * @since 1.0.0
 */
@Internal
public abstract class AbstractSqlRepositoryOperations<RS, PS, Exc extends Exception>
    extends AbstractRepositoryOperations implements ApplicationContextProvider,
    PreparedQueryDecorator,
    MethodContextAwareStoredQueryDecorator,
    HintsCapableRepository {

    protected static final Logger QUERY_LOG = DataSettings.QUERY_LOG;
    protected final String dataSourceName;
    @SuppressWarnings("WeakerAccess")
    protected final ResultReader<RS, String> columnNameResultSetReader;
    @SuppressWarnings("WeakerAccess")
    protected final ResultReader<RS, Integer> columnIndexResultSetReader;
    @SuppressWarnings("WeakerAccess")
    protected final QueryStatement<PS, Integer> preparedStatementWriter;
    @Nullable
    protected final JsonMapper jsonMapper;
    protected final SqlJsonColumnMapperProvider<RS> sqlJsonColumnMapperProvider;
    protected final Map<Class, SqlQueryBuilder> queryBuilders = new HashMap<>(10);
    protected final PropertyPlaceholderResolver propertyPlaceholderResolver;
    protected final VectorScoringSupportResolver vectorScoringSupportResolver;
    protected final VectorParameterBinder vectorParameterBinder;
    protected final Map<Class, String> repositoriesWithHardcodedDataSource = new HashMap<>(10);
    private final Map<QueryKey, SqlStoredQuery> entityInserts = new ConcurrentHashMap<>(10);
    private final Map<QueryKey, SqlStoredQuery> entityUpdates = new ConcurrentHashMap<>(10);
    private final Map<Association, String> associationInserts = new ConcurrentHashMap<>(10);
    private final DatabaseConversionContextFactory conversionContextFactory;

    /**
     * Default constructor.
     *
     * @param dataSourceName              The datasource name
     * @param columnNameResultSetReader   The column name result reader
     * @param columnIndexResultSetReader  The column index result reader
     * @param preparedStatementWriter     The prepared statement writer
     * @param dateTimeProvider            The date time provider
     * @param runtimeEntityRegistry       The entity registry
     * @param beanContext                 The bean context
     * @param conversionService           The conversion service
     * @param attributeConverterRegistry  The attribute converter registry
     * @param jsonMapper                  The JSON mapper
     * @param sqlJsonColumnMapperProvider The SQL JSON column mapper provider
     * @param conversionContextFactory .  The conversion context factory
     */
    protected AbstractSqlRepositoryOperations(
        String dataSourceName,
        ResultReader<RS, String> columnNameResultSetReader,
        ResultReader<RS, Integer> columnIndexResultSetReader,
        QueryStatement<PS, Integer> preparedStatementWriter,
        DateTimeProvider<Object> dateTimeProvider,
        RuntimeEntityRegistry runtimeEntityRegistry,
        BeanContext beanContext,
        DataConversionService conversionService,
        AttributeConverterRegistry attributeConverterRegistry,
        @Nullable
        JsonMapper jsonMapper,
        SqlJsonColumnMapperProvider<RS> sqlJsonColumnMapperProvider,
        DatabaseConversionContextFactory conversionContextFactory) {
        super(dateTimeProvider, runtimeEntityRegistry, conversionService, attributeConverterRegistry);
        this.dataSourceName = dataSourceName;
        this.columnNameResultSetReader = columnNameResultSetReader;
        this.columnIndexResultSetReader = columnIndexResultSetReader;
        this.preparedStatementWriter = preparedStatementWriter;
        this.jsonMapper = jsonMapper;
        this.sqlJsonColumnMapperProvider = sqlJsonColumnMapperProvider;
        this.conversionContextFactory = conversionContextFactory;
        this.vectorScoringSupportResolver = beanContext.findBean(VectorScoringSupportResolver.class)
            .orElseThrow(() -> new IllegalStateException("Missing VectorScoringSupportResolver bean"));
        @SuppressWarnings({"unchecked", "rawtypes"})
        Collection<VectorTypeConverter<?>> vectorTypeConverters = (Collection) beanContext.getBeansOfType(VectorTypeConverter.class);
        this.vectorParameterBinder = VectorParameterBinder.create(vectorTypeConverters, conversionContextFactory.getDataAccessType());
        Collection<BeanDefinition<Object>> beanDefinitions = beanContext
            .getBeanDefinitions(Object.class, Qualifiers.byStereotype(Repository.class));
        for (BeanDefinition<Object> beanDefinition : beanDefinitions) {
            String targetDs = beanDefinition.stringValue(Repository.class).orElse(null);
            Class<Object> beanType = beanDefinition.getBeanType();
            if (targetDs == null || targetDs.equalsIgnoreCase(dataSourceName)) {
                SqlQueryBuilder queryBuilder = new SqlQueryBuilder(beanDefinition.getAnnotationMetadata());
                queryBuilders.put(beanType, queryBuilder);
            } else {
                repositoriesWithHardcodedDataSource.put(beanType, targetDs);
            }
        }
        this.propertyPlaceholderResolver = getApplicationContext().getEnvironment().getPlaceholderResolver();
    }

    /**
     * @return the database conversion context factory used by SQL result mappers
     */
    protected final DatabaseConversionContextFactory getConversionContextFactory() {
        return conversionContextFactory;
    }

    /**
     * @return The result reader that will check for the column existence and return null for {@link ResultReader#readDynamic(Object, Object, DataType)}
     */
    protected ResultReader<RS, String> createColumnNameResultSetReaderWithColumnExistenceAware() {
        return columnNameResultSetReader;
    }

    @Override
    public <E, R> PreparedQuery<E, R> decorate(PreparedQuery<E, R> preparedQuery) {
        return new DefaultSqlPreparedQuery<>(preparedQuery,
            (SqlStoredQuery<E, R>) ((DelegateStoredQuery<Object, Object>) preparedQuery).getStoredQueryDelegate(),
            vectorScoringSupportResolver);
    }

    @Override
    public <E, R> StoredQuery<E, R> decorate(MethodInvocationContext<?, ?> context, StoredQuery<E, R> storedQuery) {
        Class<?> repositoryType = context.getTarget().getClass();
        SqlQueryBuilder queryBuilder = findQueryBuilder(repositoryType);
        RuntimePersistentEntity<E> runtimePersistentEntity = runtimeEntityRegistry.getEntity(storedQuery.getRootEntity());
        return new DefaultSqlStoredQuery<>(storedQuery, runtimePersistentEntity, queryBuilder, conversionService);
    }

    /**
     * Prepare a statement for execution.
     *
     * @param statementFunction The statement function
     * @param preparedQuery     The prepared query
     * @param isUpdate          Is this an update
     * @param isSingleResult    Is it a single result
     * @param <T>               The query declaring type
     * @param <R>               The query result type
     * @return The prepared statement
     */
    protected <T, R> PS prepareStatement(StatementSupplier<PS> statementFunction,
                                         @NonNull PreparedQuery<T, R> preparedQuery,
                                         boolean isUpdate,
                                         boolean isSingleResult) throws Exc {
        SqlPreparedQuery<T, R> sqlPreparedQuery = getSqlPreparedQuery(preparedQuery);
        sqlPreparedQuery.prepare(null);
        if (!isUpdate) {
            sqlPreparedQuery.attachPageable(preparedQuery.getPageable(), preparedQuery.getQueryLimit(), preparedQuery.getSort(), isSingleResult);
        }

        String query = sqlPreparedQuery.getQuery();
        if (QUERY_LOG.isDebugEnabled()) {
            QUERY_LOG.debug("Executing Query: {}", query);
        }
        final PS ps;
        try {
            ps = statementFunction.create(query);
        } catch (Exception e) {
            throw new DataAccessException("Unable to prepare query [" + query + "]: " + e.getMessage(), e);
        }
        return ps;
    }

    /**
     * Set the parameter value on the given statement.
     *
     * @param preparedStatement The prepared statement
     * @param index             The index
     * @param dataType          The data type
     * @param jsonDataType      The JSON representation type if data type is JSON
     * @param value             The value
     * @param storedQuery       The SQL stored query
     */
    protected void setStatementParameter(PS preparedStatement,
                                         int index,
                                         DataType dataType,
                                         @Nullable JsonDataType jsonDataType,
                                         @Nullable Object value,
                                         SqlStoredQuery<?, ?> storedQuery) {
        if (jsonDataType == null) {
            jsonDataType = JsonDataType.DEFAULT;
        }
        Dialect dialect = storedQuery.getDialect();
        switch (dataType) {
            case UUID:
                if (value != null && dialect.requiresStringUUID(dataType)) {
                    value = value.toString();
                }
                break;
            case JSON:
                value = getJsonValue(storedQuery, jsonDataType, index, value);
                break;
            case ENTITY:
                if (value != null) {
                    RuntimePersistentProperty<Object> idReader = getIdReader(value);
                    Object id = idReader.getProperty().get(value);
                    if (id == null) {
                        throw new DataAccessException("Supplied entity is a transient instance: " + value);
                    }
                    setStatementParameter(preparedStatement, index, idReader.getDataType(), jsonDataType, id, storedQuery);
                    return;
                }
                break;
            default:
                break;
        }

        dataType = dialect.getDataType(dataType);

        if (value == null
            && dataType == DataType.BOOLEAN
            && dialect == Dialect.ORACLE
            && storedQuery.isDialectVersionAtLeast(SqlDialectOptions.ORACLE_23_1_0_VERSION)) {
            preparedStatementWriter.setBoolean(preparedStatement, index, null);
            return;
        }

        VectorParameterBinder.PreparedParameter preparedParameter = vectorParameterBinder.bind(dialect, dataType, value);
        dataType = preparedParameter.dataType();
        value = preparedParameter.value();

        if (QUERY_LOG.isTraceEnabled()) {
            QUERY_LOG.trace("Binding parameter at position {} to value {} with data type: {}", index, value, dataType);
        }

        // We want to avoid potential conversion for JSON because mapper already returned value ready to be set as statement parameter
        if (dataType == DataType.JSON && value != null) {
            preparedStatementWriter.setValue(preparedStatement, index, value);
            return;
        }

        preparedStatementWriter.setDynamic(preparedStatement, index, dataType, value);
    }

    @Nullable
    private Object getJsonValue(SqlStoredQuery<?, ?> storedQuery, JsonDataType jsonDataType, int index, @Nullable Object value) {
        if (value == null || value.getClass().equals(String.class)) {
            return value;
        }
        SqlJsonValueMapper sqlJsonValueMapper = sqlJsonColumnMapperProvider.getJsonValueMapper(storedQuery, jsonDataType, value);
        if (sqlJsonValueMapper == null) {
            // if json mapper is not on the classpath and object needs to use JSON value mapper
            throw new IllegalStateException("For JSON data types support Micronaut JsonMapper needs to be available on the classpath.");
        }
        try {
            return sqlJsonValueMapper.mapValue(value, jsonDataType);
        } catch (IOException e) {
            throw new DataAccessException("Failed setting JSON field parameter at index " + index, e);
        }
    }

    /**
     * Resolves a stored insert for the given entity.
     *
     * @param annotationMetadata The repository annotation metadata
     * @param repositoryType     The repository type
     * @param rootEntity         The root entity
     * @param persistentEntity   The persistent entity
     * @param <E>                The entity type
     * @return The insert
     */
    @NonNull
    protected <E> SqlStoredQuery<E, E> resolveEntityInsert(AnnotationMetadata annotationMetadata,
                                                           Class<?> repositoryType,
                                                           @NonNull Class<E> rootEntity,
                                                           @NonNull RuntimePersistentEntity<E> persistentEntity) {

        //noinspection unchecked
        return entityInserts.computeIfAbsent(new QueryKey(repositoryType, rootEntity), (queryKey) -> {
            var criteriaBuilder = new RuntimeCriteriaBuilder(runtimeEntityRegistry);
            final SqlQueryBuilder queryBuilder = findQueryBuilder(repositoryType);
            final QueryResult queryResult = Objects.requireNonNull(criteriaBuilder.createCriteriaInsert(rootEntity).build(annotationMetadata, queryBuilder));
            final QueryResult newQueryResult = replaceQueryPlaceholders(queryResult);

            return new DefaultSqlStoredQuery<>(QueryResultStoredQuery.single(OperationType.INSERT, "Custom insert", AnnotationMetadata.EMPTY_METADATA, newQueryResult, rootEntity), persistentEntity, queryBuilder, getConversionService());
        });
    }

    /**
     * Builds a join table insert.
     *
     * @param repositoryType   The repository type
     * @param persistentEntity The entity
     * @param association      The association
     * @param <T>              The entity generic type
     * @return The insert statement
     */
    protected <T> String resolveAssociationInsert(Class repositoryType,
                                                  RuntimePersistentEntity<T> persistentEntity,
                                                  RuntimeAssociation<T> association) {
        return associationInserts.computeIfAbsent(association, association1 -> {
            final SqlQueryBuilder queryBuilder = findQueryBuilder(repositoryType);
            return queryBuilder.buildJoinTableInsert(persistentEntity, association1);
        });
    }

    /**
     * Resolves a stored update for the given entity.
     *
     * @param annotationMetadata The repository annotation metadata
     * @param repositoryType     The repository type
     * @param rootEntity         The root entity
     * @param persistentEntity   The persistent entity
     * @param <E>                The entity type
     * @return The insert
     */
    @NonNull
    protected <E> SqlStoredQuery<E, E> resolveEntityUpdate(AnnotationMetadata annotationMetadata,
                                                           Class<?> repositoryType,
                                                           @NonNull Class<E> rootEntity,
                                                           @NonNull RuntimePersistentEntity<E> persistentEntity) {

        final QueryKey key = new QueryKey(repositoryType, rootEntity);
        //noinspection unchecked
        return entityUpdates.computeIfAbsent(key, (queryKey) -> {
            final SqlQueryBuilder queryBuilder = findQueryBuilder(repositoryType);

            var criteriaBuilder = new RuntimeCriteriaBuilder(runtimeEntityRegistry);
            var criteriaUpdate = criteriaBuilder.createCriteriaUpdate(rootEntity);
            var root = criteriaUpdate.getRoot();

            criteriaUpdate.where(
                criteriaBuilder.equal(root.id(), criteriaBuilder.parameter(Object.class))
            );

            persistentEntity.getPersistentProperties()
                .stream().filter(p ->
                    !(p instanceof Association association && association.isForeignKey()) &&
                        p.getAnnotationMetadata().booleanValue(AutoPopulated.class, AutoPopulated.UPDATABLE).orElse(true)
                )
                .forEach(prop -> criteriaUpdate.set(prop.getName(), criteriaBuilder.parameter(prop.getType())));

            final QueryResult queryResult = Objects.requireNonNull(criteriaUpdate.build(annotationMetadata, queryBuilder));
            final QueryResult newQueryResult = replaceQueryPlaceholders(queryResult);
            return new DefaultSqlStoredQuery<>(
                QueryResultStoredQuery.single(OperationType.UPDATE, "Custom update", AnnotationMetadata.EMPTY_METADATA, newQueryResult, rootEntity),
                persistentEntity,
                queryBuilder,
                getConversionService()
            );
        });
    }

    /**
     * Resolve SQL insert association operation.
     *
     * @param repositoryType   The repository type
     * @param association      The association
     * @param persistentEntity The persistent entity
     * @param entity           The entity
     * @param <T>              The entity type
     * @return The operation
     */
    protected <T> SqlStoredQuery<T, ?> resolveSqlInsertAssociation(Class<?> repositoryType, RuntimeAssociation<T> association, RuntimePersistentEntity<T> persistentEntity, T entity) {
        String sqlInsert = resolveEnvPlaceholderValues(resolveAssociationInsert(repositoryType, persistentEntity, association));
        final SqlQueryBuilder queryBuilder = findQueryBuilder(repositoryType);
        List<QueryParameterBinding> parameters = new ArrayList<>();
        for (Map.Entry<PersistentProperty, Object> property : idPropertiesWithValues(persistentEntity.getIdentity(), entity).toList()) {
            parameters.add(new QueryParameterBinding() {

                @Override
                public String getName() {
                    return property.getKey().getName();
                }

                @Override
                public DataType getDataType() {
                    return property.getKey().getDataType();
                }

                @Override
                public JsonDataType getJsonDataType() {
                    return property.getKey().getJsonDataType();
                }

                @Override
                @Nullable
                public Class<?> getParameterConverterClass() {
                    AnnotationValue<TypeDef> typeDefAnnotationValue = property.getKey()
                        .getAnnotationMetadata()
                        .getAnnotation(TypeDef.class);
                    if (typeDefAnnotationValue != null) {
                        return
                            typeDefAnnotationValue.annotationClassValue("converter")
                                .flatMap(AnnotationClassValue::getType)
                                .orElse(null);
                    }
                    return null;
                }

                @Override
                @Nullable
                public Object getValue() {
                    return property.getValue();
                }
            });
        }
        for (PersistentPropertyPath pp : idProperties(association.getAssociatedEntity().getIdentity()).toList()) {
            parameters.add(new QueryParameterBinding() {

                @Override
                public String getName() {
                    return pp.getProperty().getName();
                }

                @Override
                public DataType getDataType() {
                    return pp.getProperty().getDataType();
                }

                @Override
                public JsonDataType getJsonDataType() {
                    return pp.getProperty().getJsonDataType();
                }

                @Override
                public String[] getPropertyPath() {
                    return pp.getArrayPath();
                }

                @Override
                @Nullable
                public Class<?> getParameterConverterClass() {
                    AnnotationValue<TypeDef> typeDefAnnotationValue = pp.getProperty()
                        .getAnnotationMetadata()
                        .getAnnotation(TypeDef.class);
                    if (typeDefAnnotationValue != null) {
                        return typeDefAnnotationValue
                            .annotationClassValue("converter")
                            .flatMap(AnnotationClassValue::getType)
                            .orElse(null);
                    } else {
                        return null;
                    }
                }
            });
        }

        RuntimePersistentEntity associatedEntity = association.getAssociatedEntity();
        return new DefaultSqlStoredQuery<>(new BasicStoredQuery<>(sqlInsert, new String[0], parameters, persistentEntity.getIntrospection().getBeanType(), Object.class, OperationType.INSERT), associatedEntity, queryBuilder, getConversionService());
    }

    private SqlQueryBuilder findQueryBuilder(Class<?> repositoryType) {
        SqlQueryBuilder queryBuilder = queryBuilders.get(repositoryType);
        if (queryBuilder != null) {
            return queryBuilder;
        }
        String hardcodedDatasource = repositoriesWithHardcodedDataSource.get(repositoryType);
        if (hardcodedDatasource != null) {
            throw new IllegalStateException("Repository [" + repositoryType + "] requires datasource: [" + hardcodedDatasource + "] but this repository operations uses: [" + dataSourceName + "]");
        }
        throw new IllegalStateException("Cannot find a query builder for repository: [" + repositoryType + "]");
    }

    private Stream<PersistentPropertyPath> idProperties(PersistentProperty property) {
        List<PersistentPropertyPath> paths = new ArrayList<>();
        PersistentEntityUtils.traversePersistentProperties(property, (associations, persistentProperty) -> {
            paths.add(new PersistentPropertyPath(associations, persistentProperty));
        });
        return paths.stream();
    }

    private Stream<Map.Entry<PersistentProperty, Object>> idPropertiesWithValues(PersistentProperty property, Object value) {
        List<Map.Entry<PersistentProperty, Object>> values = new ArrayList<>();
        PersistentEntityUtils.traversePersistentProperties(property, (associations, persistentProperty) -> {
            values.add(new AbstractMap.SimpleEntry<>(persistentProperty, new PersistentPropertyPath(associations, persistentProperty).getPropertyValue(value)));
        });
        return values.stream();
    }

    protected final <E, R> SqlPreparedQuery<E, R> getSqlPreparedQuery(PreparedQuery<E, R> preparedQuery) {
        if (preparedQuery instanceof SqlPreparedQuery<E, R> sqlPreparedQuery) {
            return sqlPreparedQuery;
        }
        throw new IllegalStateException("Expected for prepared query to be of type: SqlPreparedQuery got: " + preparedQuery.getClass().getName());
    }

    protected final <E, R> SqlStoredQuery<E, R> getSqlStoredQuery(@Nullable StoredQuery<E, R> storedQuery) {
        if (storedQuery instanceof SqlStoredQuery<E, R> sqlStoredQuery) {
            if (sqlStoredQuery.isExpandableQuery() && !(sqlStoredQuery instanceof SqlPreparedQuery)) {
                return new DefaultSqlPreparedQuery<>(sqlStoredQuery, vectorScoringSupportResolver);
            }
            return sqlStoredQuery;
        }
        if (storedQuery == null) {
            throw new IllegalStateException("Expected for stored query to be of type: SqlStoredQuery got: null");
        }
        throw new IllegalStateException("Expected for prepared query to be of type: SqlStoredQuery got: " + storedQuery.getClass().getName());
    }

    /**
     * Does supports batch for update queries.
     *
     * @param persistentEntity The persistent entity
     * @param sqlStoredQuery   The sqlStoredQuery
     * @return true if supported
     */
    protected boolean isSupportsBatchInsert(PersistentEntity persistentEntity, SqlStoredQuery<?, ?> sqlStoredQuery) {
        return SqlBatchSupport.isSupportsBatchInsert(persistentEntity, sqlStoredQuery);
    }

    /**
     * Does supports batch for update queries.
     *
     * @param persistentEntity The persistent entity
     * @param dialect          The dialect
     * @return true if supported
     */
    protected boolean isSupportsBatchInsert(PersistentEntity persistentEntity, Dialect dialect) {
        return SqlBatchSupport.isSupportsBatchInsert(persistentEntity, dialect);
    }

    /**
     * Does support batch for update queries.
     *
     * @param persistentEntity The persistent entity
     * @param sqlStoredQuery   The sqlStoredQuery
     * @return true if supported
     */
    protected boolean isSupportsBatchUpdate(PersistentEntity persistentEntity, SqlStoredQuery<?, ?> sqlStoredQuery) {
        if (sqlStoredQuery.getOperationType() == OperationType.UPDATE_RETURNING) {
            return false;
        }
        if (sqlStoredQuery.getOperationType() != OperationType.UPSERT
            || !persistentEntity.hasIdentity()
            || !persistentEntity.getIdentity().isGenerated()) {
            return true;
        }
        // Generic generated-key results don't identify which item in a mixed upsert batch produced each key.
        return CollectionUtils.isNotEmpty(sqlStoredQuery.getOutParameterBindings());
    }

    /**
     * Does supports batch for delete queries.
     *
     * @param persistentEntity The persistent entity
     * @param dialect          The dialect
     * @return true if supported
     */
    protected boolean isSupportsBatchDelete(PersistentEntity persistentEntity, Dialect dialect) {
        return true;
    }

    /**
     * Creates {@link SqlTypeMapper} for reading results from single column into an entity. For now, we support reading from JSON column,
     * however in support we might add XML support etc.
     *
     * @param sqlStoredQuery   the SQL prepared query
     * @param columnName       the column name where we are reading from
     * @param jsonDataType     the JSON representation type
     * @param resultSetType    resultSetType the result set type (different for R2DBC and JDBC)
     * @param persistentEntity the persistent entity
     * @param loadListener     the load listener if needed after entity loaded
     * @param <T>              the entity type
     * @param <R>              the result type
     * @return the {@link SqlTypeMapper} able to decode from column value into given type
     */
    protected final <T, R> SqlTypeMapper<RS, R> createQueryResultMapper(SqlStoredQuery<?, ?> sqlStoredQuery,
                                                                        String columnName,
                                                                        JsonDataType jsonDataType,
                                                                        Class<RS> resultSetType,
                                                                        RuntimePersistentEntity<T> persistentEntity,
                                                                        @Nullable
                                                                        BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener) {
        QueryResultInfo queryResultInfo = sqlStoredQuery.getQueryResultInfo();
        if (queryResultInfo != null && queryResultInfo.getType() != io.micronaut.data.annotation.QueryResult.Type.JSON) {
            throw new IllegalStateException("Unexpected query result type: " + queryResultInfo.getType());
        }
        return createJsonQueryResultMapper(sqlStoredQuery, columnName, jsonDataType, resultSetType, persistentEntity, loadListener);
    }

    /**
     * Return an indicator telling whether prepared query result produces JSON result.
     *
     * @param preparedQuery   the prepared query
     * @param queryResultInfo the query result info, if not null will hold info about result type
     * @return true if result is JSON
     */
    protected final boolean isJsonResult(StoredQuery<?, ?> preparedQuery, @Nullable QueryResultInfo queryResultInfo) {
        if (preparedQuery.isCount()) {
            return false;
        }
        return queryResultInfo != null && queryResultInfo.getType() == io.micronaut.data.annotation.QueryResult.Type.JSON;
    }

    /**
     * Inserting JSON entity representation (like Oracle Json View) can generate new id, and we support retrieval only numeric auto generated ids.
     *
     * @param storedQuery      the stored query
     * @param persistentEntity the persistent entity
     * @return true if entity being inserted is JSON entity representation with auto generated numeric id
     */
    protected final boolean isJsonEntityGeneratedId(StoredQuery<?, ?> storedQuery, PersistentEntity persistentEntity) {
        if (!storedQuery.isJsonEntity()) {
            return false;
        }
        if (!persistentEntity.hasIdentity()) {
            return false;
        }
        return persistentEntity.getIdentity().getDataType().isNumeric();
    }

    /**
     * Gets column name for JSON result. If {@link io.micronaut.data.annotation.QueryResult} annotation is present,
     * takes column value from there, otherwise defaults to 'DATA' column name.
     *
     * @param queryResultInfo the query result info from the {@link io.micronaut.data.annotation.QueryResult} annotation, null if annotation not present
     * @return the JSON column name
     */
    protected final String getJsonColumn(@Nullable QueryResultInfo queryResultInfo) {
        if (queryResultInfo != null) {
            return Objects.requireNonNullElse(queryResultInfo.getColumnName(), io.micronaut.data.annotation.QueryResult.DEFAULT_COLUMN);
        }
        return io.micronaut.data.annotation.QueryResult.DEFAULT_COLUMN;
    }

    /**
     * Gets JSON data type for JSON result. If {@link io.micronaut.data.annotation.QueryResult} annotation is present,
     * takes data type value from there, otherwise defaults to {@link JsonDataType#DEFAULT}.
     *
     * @param queryResultInfo the query result info from the {@link io.micronaut.data.annotation.QueryResult} annotation, null if annotation not present
     * @return the JSON data type
     */
    protected final JsonDataType getJsonDataType(@Nullable QueryResultInfo queryResultInfo) {
        if (queryResultInfo != null) {
            return Objects.requireNonNullElse(queryResultInfo.getJsonDataType(), JsonDataType.DEFAULT);
        }
        return JsonDataType.DEFAULT;
    }

    /**
     * Replaces placeholders in the given query result with actual values.
     *
     * @param queryResult The query result to modify
     * @return A new query result with replaced placeholders
     */
    protected final QueryResult replaceQueryPlaceholders(QueryResult queryResult) {
        return new QueryResult() {
            @NonNull
            @Override
            public String getQuery() {
                return resolveEnvPlaceholderValues(queryResult.getQuery());
            }

            @Override
            public List<String> getQueryParts() {
                return queryResult.getQueryParts().stream().map(AbstractSqlRepositoryOperations.this::resolveEnvPlaceholderValues).toList();
            }

            /**
             * Returns the parameters binding for this query.
             *
             * @return the parameters binding
             */
            @Override
            public List<io.micronaut.data.model.query.builder.QueryParameterBinding> getParameterBindings() {
                return queryResult.getParameterBindings();
            }

            @Override
            public Map<String, String> getAdditionalRequiredParameters() {
                return queryResult.getAdditionalRequiredParameters();
            }
        };
    }

    /**
     * Creates {@link JsonQueryResultMapper} for JSON deserialization.
     *
     * @param sqlStoredQuery   the SQL prepared query
     * @param columnName       the column name where query result is stored
     * @param jsonDataType     the json representation type
     * @param resultSetType    the result set type
     * @param persistentEntity the persistent entity
     * @param loadListener     the load listener if needed after entity loaded
     * @param <T>              the entity type
     * @return the {@link JsonQueryResultMapper}
     */
    private <T, R> JsonQueryResultMapper<T, RS, R> createJsonQueryResultMapper(SqlStoredQuery<?, ?> sqlStoredQuery,
                                                                               String columnName,
                                                                               JsonDataType jsonDataType,
                                                                               Class<RS> resultSetType,
                                                                               RuntimePersistentEntity<T> persistentEntity,
                                                                               @Nullable BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener) {
        SqlJsonColumnReader<RS> jsonColumnReader = sqlJsonColumnMapperProvider.getJsonColumnReader(sqlStoredQuery, resultSetType);
        return new JsonQueryResultMapper<>(columnName, jsonDataType, persistentEntity, columnNameResultSetReader,
            Objects.requireNonNull(jsonColumnReader), loadListener);
    }

    /**
     * @return The first result set index.
     * @since 4.2.0
     */
    protected abstract Integer getFirstResultSetIndex();

    protected abstract SqlTypeMapper<RS, Tuple> createTupleMapper();

    /**
     * Creates a result mapper.
     *
     * @param preparedQuery     The prepared query
     * @param rsType            The result set type
     * @param <E>               The entity type
     * @param <R>               The result type
     * @return The new mapper
     * @since 4.2.0
     */
    protected <E, R> SqlTypeMapper<RS, R> createMapper(SqlStoredQuery<E, R> preparedQuery, Class<RS> rsType) {
        if (preparedQuery.getResultType().equals(io.micronaut.data.model.search.SearchResults.class)) {
            return (SqlTypeMapper<RS, R>) createTextSearchResultsMapper(preparedQuery, rsType);
        }
        if (preparedQuery.getResultType().equals(SearchResults.class)) {
            return (SqlTypeMapper<RS, R>) createSearchResultsMapper(preparedQuery, rsType);
        }
        if (preparedQuery.getResultType().equals(Tuple.class)) {
            return (SqlTypeMapper<RS, R>) createTupleMapper();
        }
        if (preparedQuery.getResultType().equals(Object[].class)) {
            SqlTypeMapper<RS, Tuple> tupleMapper = createTupleMapper();
            return new SqlTypeMapper<>() {
                @Override
                public boolean hasNext(RS resultSet) {
                    return tupleMapper.hasNext(resultSet);
                }

                @Override
                public @Nullable R map(RS object, Class<R> type) throws DataAccessException {
                    Tuple tuple = tupleMapper.map(object, Tuple.class);
                    return tuple == null ? null : (R) tuple.toArray();
                }

                @Override
                public @Nullable Object read(RS object, String name) {
                    return tupleMapper.read(object, name);
                }
            };
        }
        BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener;
        RuntimePersistentEntity<E> persistentEntity = preparedQuery.getPersistentEntity();
        boolean isEntityResult = preparedQuery.getResultDataType() == DataType.ENTITY;
        if (isEntityResult) {
            loadListener = (loadedEntity, o) -> {
                if (loadedEntity.hasPostLoadEventListeners()) {
                    return triggerPostLoad(o, loadedEntity, preparedQuery.getAnnotationMetadata());
                } else {
                    return o;
                }
            };
        } else {
            loadListener = null;
        }
        QueryResultInfo queryResultInfo = preparedQuery.getQueryResultInfo();
        if (isJsonResult(preparedQuery, queryResultInfo)) {
            String column = getJsonColumn(queryResultInfo);
            JsonDataType jsonDataType = getJsonDataType(queryResultInfo);
            return createQueryResultMapper(preparedQuery, column, jsonDataType, rsType, persistentEntity, loadListener);
        }
        boolean isDtoProjection = isDtoProjection(preparedQuery);
        if (isEntityResult) {
            ResultReader<RS, String> resultReader =
                isDtoProjection ? createColumnNameResultSetReaderWithColumnExistenceAware() : columnNameResultSetReader;
            return new SqlResultEntityTypeMapper<>(
                getEntity(preparedQuery.getResultType()),
                resultReader,
                preparedQuery.getJoinPaths(),
                sqlJsonColumnMapperProvider.getJsonColumnReader(preparedQuery, rsType),
                loadListener,
                conversionService,
                conversionContextFactory,
                preparedQuery.isOptionalEmbeddedProjection());
        }
        if (isDtoProjection) {
            RuntimePersistentEntity<R> resultPersistentEntity = getEntity(preparedQuery.getResultType());
            RuntimePersistentEntity<R> dtoPersistentEntity = getDtoPersistentEntity(
                preparedQuery,
                persistentEntity,
                resultPersistentEntity
            );
            return new SqlResultEntityTypeMapper<>(
                dtoPersistentEntity,
                columnNameResultSetReader,
                preparedQuery.getJoinPaths(),
                sqlJsonColumnMapperProvider.getJsonColumnReader(preparedQuery, rsType),
                null,
                conversionService,
                conversionContextFactory);
        }
        return new SqlTypeMapper<>() {
            @Override
            public boolean hasNext(RS resultSet) {
                return columnIndexResultSetReader.next(resultSet);
            }

            @Override
            @Nullable
            public R map(RS rs, Class<R> type) throws DataAccessException {
                Object v = columnIndexResultSetReader.readDynamic(rs, getFirstResultSetIndex(), preparedQuery.getResultDataType());
                if (v == null) {
                    return null;
                } else if (type.isInstance(v)) {
                    return (R) v;
                } else {
                    return columnIndexResultSetReader.convertRequired(v, type);
                }
            }

            @Override
            public Object read(RS object, String name) {
                throw new IllegalStateException("Not supported!");
            }
        };
    }

    /**
     * Creates a {@link SearchResultsMapper} that maps each row to an entity + score pair.
     *
     * <p>The underlying query is expected to return all columns required to materialize the entity plus a numeric
     * score column named {@code mn_score}. The {@code mn_score} value is then normalized (when applicable) using
     * the resolved {@link ScoringFunction}.
     *
     * @param preparedQuery The SQL prepared query
     * @param rsType The result set type (different for R2DBC and JDBC)
     * @param <E> The entity type
     * @return A mapper for row-by-row mapping of {@link SearchResults}
     */
    protected <E> SearchResultsMapper<RS, E> createSearchResultsResultMapper(SqlStoredQuery<E, ?> preparedQuery, Class<RS> rsType) {
        RuntimePersistentEntity<E> persistentEntity = preparedQuery.getPersistentEntity();
        SqlTypeMapper<RS, E> entityMapper;
        // runtime-built criteria queries don't flag isJsonEntity(), so read the representation off the metadata
        String jsonEntityColumn = DataAnnotationUtils.hasJsonEntityRepresentationAnnotation(preparedQuery.getAnnotationMetadata()) ? jsonEntityColumn(preparedQuery) : null;
        if (jsonEntityColumn != null) {
            // the entity is one JSON column, selected next to the score
            entityMapper = createJsonQueryResultMapper(preparedQuery, jsonEntityColumn, JsonDataType.DEFAULT, rsType, persistentEntity, null);
        } else {
            entityMapper = new SqlResultEntityTypeMapper<>(
                getEntity(persistentEntity.getIntrospection().getBeanType()),
                preparedQuery.isDtoProjection() ? createColumnNameResultSetReaderWithColumnExistenceAware() : columnNameResultSetReader,
                preparedQuery.getJoinPaths(),
                sqlJsonColumnMapperProvider.getJsonColumnReader(preparedQuery, rsType),
                null,
                conversionService,
                conversionContextFactory);
        }
        return new SearchResultsMapper<>(
            entityMapper,
            columnNameResultSetReader,
            "mn_score",
            resolveVectorScoringFunction(preparedQuery),
            TextSearchSupport.highlightedProperties(preparedQuery.getQuery(), persistentEntity)
        );
    }

    /**
     * @param storedQuery A query over an entity stored as one JSON column
     * @return The column, from {@code @EntityRepresentation(column)}, or {@code null} when the metadata lacks it
     */
    @Nullable
    private static String jsonEntityColumn(SqlStoredQuery<?, ?> storedQuery) {
        AnnotationValue<EntityRepresentation> representation = storedQuery.getAnnotationMetadata().getAnnotation(EntityRepresentation.class);
        return representation == null ? null : representation.stringValue("column").orElse(null);
    }

    /**
     * Creates a {@link SqlTypeMapper} that maps the entire result set into a single {@link SearchResults} instance.
     *
     * <p>This mapper delegates row mapping to {@link #createSearchResultsResultMapper(SqlStoredQuery, Class)} and
     * then collects all rows using {@link SearchResultsMapper#mapAll(Object, Class)}.
     *
     * @param preparedQuery The SQL prepared query
     * @param rsType The result set type (different for R2DBC and JDBC)
     * @param <E> The entity type
     * @return A mapper that maps the whole result set into {@link SearchResults}
     */
    protected <E> SqlTypeMapper<RS, SearchResults<E>> createSearchResultsMapper(SqlStoredQuery<E, ?> preparedQuery, Class<RS> rsType) {
        RuntimePersistentEntity<E> persistentEntity = preparedQuery.getPersistentEntity();
        SearchResultsMapper<RS, E> mapper = createSearchResultsResultMapper(preparedQuery, rsType);
        return new SqlTypeMapper<>() {
            @Override
            public @NonNull SearchResults<@NonNull E> map(RS object, @NonNull Class<SearchResults<@NonNull E>> type) {
                return mapper.mapAll(object, persistentEntity.getIntrospection().getBeanType());
            }

            @Override
            public @Nullable Object read(RS object, @NonNull String name) {
                throw new IllegalStateException("Not supported!");
            }

            @Override
            public boolean hasNext(RS resultSet) {
                return mapper.hasNext(resultSet);
            }
        };
    }

    /**
     * Creates a {@link SqlTypeMapper} that maps the entire result set into a single
     * {@link io.micronaut.data.model.search.SearchResults} instance.
     *
     * @param preparedQuery The SQL prepared query
     * @param rsType The result set type (different for R2DBC and JDBC)
     * @param <E> The entity type
     * @return A mapper that maps the whole result set into {@link io.micronaut.data.model.search.SearchResults}
     * @since 5.3.0
     */
    protected <E> SqlTypeMapper<RS, io.micronaut.data.model.search.SearchResults<E>> createTextSearchResultsMapper(SqlStoredQuery<E, ?> preparedQuery, Class<RS> rsType) {
        RuntimePersistentEntity<E> persistentEntity = preparedQuery.getPersistentEntity();
        SearchResultsMapper<RS, E> mapper = createSearchResultsResultMapper(preparedQuery, rsType);
        return new SqlTypeMapper<>() {
            @Override
            public io.micronaut.data.model.search.@NonNull SearchResults<@NonNull E> map(RS object, @NonNull Class<io.micronaut.data.model.search.SearchResults<@NonNull E>> type) {
                return mapper.mapAllSearchResults(object, persistentEntity.getIntrospection().getBeanType());
            }

            @Override
            public @Nullable Object read(RS object, @NonNull String name) {
                throw new IllegalStateException("Not supported!");
            }

            @Override
            public boolean hasNext(RS resultSet) {
                return mapper.hasNext(resultSet);
            }
        };
    }

    /**
     * Resolves scoring function metadata used for similarity normalization in {@link SearchResultsMapper}.
     *
     * @param preparedQuery The SQL query metadata
     * @return The resolved scoring function, or {@code null} when no function applies
     */
    @Nullable
    protected final ScoringFunction resolveVectorScoringFunction(SqlStoredQuery<?, ?> preparedQuery) {
        if (preparedQuery.isTextSearch()) {
            // A relevance rank, not a vector distance: nothing to normalize
            return null;
        }
        if (preparedQuery instanceof DefaultSqlPreparedQuery<?, ?> sqlPreparedQuery) {
            return sqlPreparedQuery.getVectorScoringFunction();
        }
        return vectorScoringSupportResolver.resolve(preparedQuery.getDialect()).defaultScoringFunction(preparedQuery.getQuery());
    }

    /**
     * Resolves the DTO entity of a query, reusing the one built earlier for the same stored query.
     *
     * @param query                  The query
     * @param persistentEntity       The root entity of the query
     * @param resultPersistentEntity The entity of the result type
     * @param <E>                    The entity type
     * @param <R>                    The result type
     * @return The DTO entity
     */
    private <E, R> RuntimePersistentEntity<R> getDtoPersistentEntity(SqlStoredQuery<E, R> query,
                                                                     RuntimePersistentEntity<E> persistentEntity,
                                                                     RuntimePersistentEntity<R> resultPersistentEntity) {
        AnnotationMetadata annotationMetadata = query.getAnnotationMetadata();
        DefaultSqlStoredQuery<E, R> storedQuery = null;
        if (query instanceof DefaultSqlStoredQuery<E, R> defaultSqlStoredQuery) {
            storedQuery = defaultSqlStoredQuery;
        } else if (query instanceof DefaultSqlPreparedQuery<E, R> preparedQuery
            && preparedQuery.sqlStoredQuery instanceof DefaultSqlStoredQuery<E, R> defaultSqlStoredQuery) {
            storedQuery = defaultSqlStoredQuery;
        }
        if (storedQuery == null) {
            return resolveDtoPersistentEntity(annotationMetadata, persistentEntity, resultPersistentEntity);
        }
        RuntimePersistentEntity<R> dtoPersistentEntity = storedQuery.getDtoPersistentEntity(annotationMetadata, persistentEntity, resultPersistentEntity);
        if (dtoPersistentEntity == null) {
            dtoPersistentEntity = resolveDtoPersistentEntity(annotationMetadata, persistentEntity, resultPersistentEntity);
            storedQuery.setDtoPersistentEntity(annotationMetadata, persistentEntity, resultPersistentEntity, dtoPersistentEntity);
        }
        return dtoPersistentEntity;
    }

    protected final <E, R> RuntimePersistentEntity<R> resolveDtoPersistentEntity(AnnotationMetadata annotationMetadata,
                                                                                 RuntimePersistentEntity<E> persistentEntity,
                                                                                 RuntimePersistentEntity<R> resultPersistentEntity) {
        List<AnnotationValue<Projection>> projections = annotationMetadata.getAnnotationValuesByType(Projection.class);
        if (projections != null && !projections.isEmpty()) {
            if (projections.size() != resultPersistentEntity.getPersistentProperties().size()) {
                throw new IllegalStateException("Number of projections does not match persistent entity properties");
            }
            Collection<RuntimePersistentProperty<R>> dtoProps = resultPersistentEntity.getPersistentProperties();
            Iterator<RuntimePersistentProperty<R>> dtoIter = dtoProps.iterator();
            List<BeanProperty<R, Object>> properties = new ArrayList<>(projections.size());
            for (AnnotationValue<Projection> projectionAnnotationValue : projections) {
                RuntimePersistentProperty<R> dtoProp = dtoIter.next();
                String propertyName = projectionAnnotationValue.stringValue().orElseThrow();
                RuntimePersistentProperty<E> propertyByName = persistentEntity.getPropertyByName(propertyName);
                if (propertyByName == null) {
                    throw new IllegalStateException("Cannot find projection property [" + propertyName + "] for entity [" + persistentEntity.getName() + "]");
                }
                BeanProperty<R, Object> entityProperty = (BeanProperty<R, Object>) propertyByName.getProperty();
                MutableAnnotationMetadata mutableAnnotationMetadata = new MutableAnnotationMetadata();
                mutableAnnotationMetadata.addAnnotation(Projection.class.getName(), projectionAnnotationValue.getValues());
                AnnotationMetadata propertyAnnotationMetadata = new AnnotationMetadataHierarchy(dtoProp.getAnnotationMetadata(), mutableAnnotationMetadata);
                if (isSamePropertyType(entityProperty.asArgument(), dtoProp.getProperty().asArgument())) {
                    propertyAnnotationMetadata = new AnnotationMetadataHierarchy(dtoProp.getAnnotationMetadata(), entityProperty.getAnnotationMetadata(), mutableAnnotationMetadata);
                }
                properties.add(new BeanPropertyWithAnnotationMetadata<>(
                    dtoProp.getName(),
                    dtoProp.getProperty(),
                    propertyAnnotationMetadata
                ));
            }
            return new RuntimePersistentEntity<>(
                resultPersistentEntity.getIntrospection(),
                properties
            );
        }
        return new RuntimePersistentEntity<>(
            resultPersistentEntity.getIntrospection(),
            getDtoProperties(resultPersistentEntity, persistentEntity)
        );
    }

    protected final <E, R> boolean isDtoProjection(SqlStoredQuery<E, R> storedQuery) {
        if (storedQuery.isDtoProjection()) {
            return true;
        }
        if (storedQuery.getResultDataType() != DataType.OBJECT) {
            return false;
        }
        Class<R> resultType = storedQuery.getResultType();
        if (resultType.isArray() || resultType.isPrimitive() || resultType.isEnum() || resultType.equals(Tuple.class)) {
            return false;
        }
        if (resultType.equals(String.class)
            || Number.class.isAssignableFrom(resultType)
            || CharSequence.class.isAssignableFrom(resultType)
            || java.util.Date.class.isAssignableFrom(resultType)
            || java.time.temporal.Temporal.class.isAssignableFrom(resultType)
            || resultType.equals(Boolean.class)
            || resultType.equals(Character.class)
            || resultType.equals(Object.class)) {
            return false;
        }
        try {
            BeanIntrospection<R> introspection = BeanIntrospection.getIntrospection(resultType);
            // A TypeDef identifies an explicitly mapped scalar even when its data type is OBJECT.
            return !introspection.hasStereotype(TypeDef.class);
        } catch (IntrospectionException e) {
            return false;
        }
    }

    protected final <E, R> List<BeanProperty<R, Object>> getDtoProperties(RuntimePersistentEntity<R> resultPersistentEntity,
                                                                          RuntimePersistentEntity<E> persistentEntity) {
        return resultPersistentEntity.getIntrospection().getBeanProperties().stream().map(p -> {
            if (p.hasAnnotation(MappedProperty.class)) {
                return p;
            }
            String name = p.getName();
            AnnotationValue<Projection> projection = p.getAnnotation(Projection.class);
            if (projection != null) {
                name = projection.stringValue().orElse(name);
            }
            RuntimePersistentProperty<E> entityProperty = persistentEntity.getPropertyByName(name);
            if (entityProperty == null || !isSamePropertyType(entityProperty.getProperty().asArgument(), p.asArgument())) {
                return p;
            }
            return new BeanPropertyWithAnnotationMetadata<>(
                p,
                new AnnotationMetadataHierarchy(p.getAnnotationMetadata(), entityProperty.getAnnotationMetadata())
            );
        }).toList();
    }

    private static boolean isSamePropertyType(Argument<?> entityArgument, Argument<?> dtoArgument) {
        if (!ReflectionUtils.getWrapperType(entityArgument.getType()).equals(ReflectionUtils.getWrapperType(dtoArgument.getType()))) {
            return false;
        }
        Argument<?>[] entityTypeParameters = entityArgument.getTypeParameters();
        Argument<?>[] dtoTypeParameters = dtoArgument.getTypeParameters();
        if (entityTypeParameters.length != dtoTypeParameters.length) {
            return false;
        }
        for (int i = 0; i < entityTypeParameters.length; i++) {
            if (!isSamePropertyType(entityTypeParameters[i], dtoTypeParameters[i])) {
                return false;
            }
        }
        return true;
    }

    private String resolveEnvPlaceholderValues(String value) {
        if (StringUtils.isEmpty(value)) {
            return value;
        }
        if (value.contains(propertyPlaceholderResolver.getPrefix())) {
            value = propertyPlaceholderResolver.resolveRequiredPlaceholders(value);
        }
        return value;
    }

    /**
     * Used to cache queries for entities.
     */
    private class QueryKey {
        final Class repositoryType;
        final Class entityType;

        QueryKey(Class repositoryType, Class entityType) {
            this.repositoryType = repositoryType;
            this.entityType = entityType;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (o == null || getClass() != o.getClass()) {
                return false;
            }
            QueryKey queryKey = (QueryKey) o;
            return repositoryType.equals(queryKey.repositoryType) &&
                entityType.equals(queryKey.entityType);
        }

        @Override
        public int hashCode() {
            return Objects.hash(repositoryType, entityType);
        }
    }


    /**
     * Functional interface used to supply a statement.
     *
     * @param <PS> The prepared statement type
     */
    @FunctionalInterface
    protected interface StatementSupplier<PS> {
        PS create(String ps) throws Exception;
    }
}
