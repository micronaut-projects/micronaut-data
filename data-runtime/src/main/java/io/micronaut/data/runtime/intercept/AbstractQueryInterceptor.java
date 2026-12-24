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
package io.micronaut.data.runtime.intercept;

import io.micronaut.aop.InvocationContext;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.ArgumentUtils;
import io.micronaut.core.util.ArrayUtils;
import io.micronaut.data.annotation.ConvertException;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.TypeRole;
import io.micronaut.data.exceptions.EmptyResultException;
import io.micronaut.data.exceptions.EntityExistsException;
import io.micronaut.data.exceptions.ExceptionConverter;
import io.micronaut.data.intercept.DataInterceptor;
import io.micronaut.data.intercept.RepositoryMethodKey;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.data.model.CursoredPageable;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.runtime.AbstractPreparedDataOperation;
import io.micronaut.data.model.runtime.BatchOperation;
import io.micronaut.data.model.runtime.DefaultStoredDataOperation;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;
import io.micronaut.data.model.runtime.EntityInstanceOperation;
import io.micronaut.data.model.runtime.EntityOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.operations.HintsCapableRepository;
import io.micronaut.data.operations.RepositoryOperations;
import io.micronaut.data.operations.async.AsyncCapableRepository;
import io.micronaut.data.operations.reactive.ReactiveCapableRepository;
import io.micronaut.data.runtime.config.DataConfiguration;
import io.micronaut.data.runtime.query.DefaultPagedQueryResolver;
import io.micronaut.data.runtime.query.DefaultPreparedQueryResolver;
import io.micronaut.data.runtime.query.DefaultStoredQueryResolver;
import io.micronaut.data.runtime.query.MethodContextAwareStoredQueryDecorator;
import io.micronaut.data.runtime.query.PagedQueryResolver;
import io.micronaut.data.runtime.query.PreparedQueryDecorator;
import io.micronaut.data.runtime.query.PreparedQueryResolver;
import io.micronaut.data.runtime.query.StoredQueryDecorator;
import io.micronaut.data.runtime.query.StoredQueryResolver;
import io.micronaut.data.runtime.query.internal.DefaultPreparedQuery;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;

import static io.micronaut.data.intercept.annotation.DataMethod.META_MEMBER_LIMIT;
import static io.micronaut.data.intercept.annotation.DataMethod.META_MEMBER_OFFSET;
import static io.micronaut.data.intercept.annotation.DataMethod.META_MEMBER_PAGE_SIZE;

/**
 * Abstract interceptor that executes a {@link Query}.
 *
 * @param <T> The declaring type
 * @param <R> The return type
 * @author graemerocher
 * @since 1.0
 */
public abstract class AbstractQueryInterceptor<T, R> implements DataInterceptor<T, R> {
    protected final ConversionService conversionService;
    protected final RepositoryOperations operations;
    protected final PreparedQueryResolver preparedQueryResolver;
    private final ConcurrentMap<RepositoryMethodKey, StoredQuery> countQueries = new ConcurrentHashMap<>(50);
    private final ConcurrentMap<RepositoryMethodKey, StoredQuery> queries = new ConcurrentHashMap<>(50);
    private final ConcurrentMap<StoredQueryKey, StoredQuery> operationQueries = new ConcurrentHashMap<>(50);
    private final StoredQueryResolver storedQueryResolver;
    private final MethodContextAwareStoredQueryDecorator storedQueryDecorator;
    private final PagedQueryResolver pagedQueryResolver;
    private final PreparedQueryDecorator preparedQueryDecorator;
    private final boolean saveAsInsert;
    private final boolean saveAssignedIdFallbackToUpdate;
    private final EntityIdentityPresenceChecker entityIdentityPresenceChecker = new DefaultEntityIdentityPresenceChecker();

    /**
     * The operation selected for a save invocation.
     */
    protected enum SaveOperation {
        INSERT,
        INSERT_WITH_UPDATE_FALLBACK,
        UPDATE
    }

    /**
     * Default constructor.
     *
     * @param operations The operations
     */
    protected AbstractQueryInterceptor(@NonNull RepositoryOperations operations) {
        ArgumentUtils.requireNonNull("operations", operations);
        this.conversionService = operations.getConversionService();
        this.operations = operations;
        var applicationContext = operations.getApplicationContext();
        this.saveAsInsert = applicationContext != null && applicationContext.getEnvironment()
            .getProperty(DataConfiguration.SAVE_AS_INSERT_PROPERTY, Boolean.class)
            .orElse(false);
        this.saveAssignedIdFallbackToUpdate = applicationContext != null && applicationContext.getEnvironment()
            .getProperty(DataConfiguration.SAVE_ASSIGNED_ID_FALLBACK_TO_UPDATE_PROPERTY, Boolean.class)
            .orElse(false);
        this.storedQueryResolver = operations instanceof StoredQueryResolver sQueryResolver ? sQueryResolver : new DefaultStoredQueryResolver() {
            @Override
            protected HintsCapableRepository getHintsCapableRepository() {
                return operations;
            }
        };
        if (operations instanceof MethodContextAwareStoredQueryDecorator methodDecorator) {
            storedQueryDecorator = methodDecorator;
        } else if (operations instanceof StoredQueryDecorator decorator) {
            storedQueryDecorator = new MethodContextAwareStoredQueryDecorator() {
                @Override
                public <E, K> StoredQuery<E, K> decorate(MethodInvocationContext<?, ?> context, StoredQuery<E, K> storedQuery) {
                    return decorator.decorate(storedQuery);
                }
            };
        } else {
            storedQueryDecorator = new MethodContextAwareStoredQueryDecorator() {
                @Override
                public <E, K> StoredQuery<E, K> decorate(MethodInvocationContext<?, ?> context, StoredQuery<E, K> storedQuery) {
                    return storedQuery;
                }
            };
        }
        this.preparedQueryResolver = operations instanceof PreparedQueryResolver resolver ? resolver : new DefaultPreparedQueryResolver() {
            @Override
            protected ConversionService getConversionService() {
                return operations.getConversionService();
            }
        };
        this.preparedQueryDecorator = operations instanceof PreparedQueryDecorator decorator ? decorator : new PreparedQueryDecorator() {
            @Override
            public <E, K> PreparedQuery<E, K> decorate(PreparedQuery<E, K> preparedQuery) {
                return preparedQuery;
            }
        };
        this.pagedQueryResolver = operations instanceof PagedQueryResolver resolver ? resolver : new DefaultPagedQueryResolver();
    }

    /**
     * Finds the requested repository operations from the root operations or one of its async/reactive variants.
     *
     * @param operationsType The operations type
     * @param <O> The operations type
     * @return The operations, if available
     * @since 5.0.0
     */
    @Internal
    @Nullable
    protected final <O> O findRepositoryOperations(@NonNull Class<O> operationsType) {
        ArgumentUtils.requireNonNull("operationsType", operationsType);
        O repositoryOperations = asRepositoryOperations(operationsType, operations);
        if (repositoryOperations != null) {
            return repositoryOperations;
        }
        if (operations instanceof AsyncCapableRepository asyncCapableRepository) {
            repositoryOperations = asRepositoryOperations(operationsType, asyncCapableRepository.async());
            if (repositoryOperations != null) {
                return repositoryOperations;
            }
        }
        if (operations instanceof ReactiveCapableRepository reactiveCapableRepository) {
            repositoryOperations = asRepositoryOperations(operationsType, reactiveCapableRepository.reactive());
            if (repositoryOperations != null) {
                return repositoryOperations;
            }
        }
        return null;
    }

    @Nullable
    private static <O> O asRepositoryOperations(Class<O> operationsType, Object repositoryOperations) {
        if (operationsType.isInstance(repositoryOperations)) {
            return operationsType.cast(repositoryOperations);
        }
        return null;
    }

    /**
     * Returns parameter values with respect of {@link Parameter} annotation.
     *
     * @param context The method invocation context
     * @return The parameters value map
     */
    @NonNull
    protected Map<String, Object> getParameterValueMap(MethodInvocationContext<?, ?> context) {
        Argument<?>[] arguments = context.getArguments();
        Object[] parameterValues = context.getParameterValues();
        Map<String, Object> valueMap = new LinkedHashMap<>(arguments.length);
        for (int i = 0; i < parameterValues.length; i++) {
            Object parameterValue = parameterValues[i];
            Argument<?> arg = arguments[i];
            valueMap.put(arg.getAnnotationMetadata().stringValue(Parameter.class).orElseGet(arg::getName), parameterValue);
        }
        return valueMap;
    }

    /**
     * Returns the return type.
     *
     * @param context The context
     * @return the return type
     */
    protected Argument<?> getReturnType(MethodInvocationContext<?, ?> context) {
        return context.getReturnType().asArgument();
    }

    @Nullable
    protected final Object convertOne(MethodInvocationContext<?, ?> context, @Nullable Object o) {
        Argument<?> argumentType = getReturnType(context);
        if (argumentType.isVoid()) {
            return null;
        }
        Class<?> type = argumentType.getType();
        if (o == null) {
            if (type == Optional.class) {
                return Optional.empty();
            }
            if (argumentType.isDeclaredNonNull() || !argumentType.isNullable()
                    && !context.getReturnType().asArgument().isNullable()) {
                throw new EmptyResultException();
            }
            return null;
        }
        boolean isOptional = false;
        if (type == Optional.class) {
            argumentType = argumentType.getFirstTypeVariable().orElse(Argument.OBJECT_ARGUMENT);
            isOptional = true;
        }
        o = convertOne(o, argumentType);
        if (isOptional) {
            return Optional.of(o);
        }
        return o;
    }

    protected final Object convertOne(Object o, Argument<?> argumentType) {
        if (argumentType.isInstance(o)) {
            return o;
        }
        return operations.getConversionService().convertRequired(o, argumentType);
    }

    /**
     * Prepares a query for the given context.
     *
     * @param <RT>       The result generic type
     * @param methodKey  The method key
     * @param context    The context
     * @return The query
     */
    @NonNull
    protected final <RT> PreparedQuery<?, RT> prepareQuery(RepositoryMethodKey methodKey,
                                                           MethodInvocationContext<T, R> context) {
        validateNullArguments(context);
        StoredQuery<?, RT> storedQuery = findStoreQuery(methodKey, context);
        Pageable pageable = storedQuery.hasPageable() ? getPageable(context) : Pageable.UNPAGED;
        PreparedQuery<?, RT> preparedQuery = preparedQueryResolver.resolveQuery(context, storedQuery, pageable);
        return preparedQueryDecorator.decorate(preparedQuery);
    }

    private <E, RT> StoredQuery<E, RT> findStoreQuery(RepositoryMethodKey methodKey, MethodInvocationContext<?, ?> context) {
        StoredQuery<E, RT> storedQuery = queries.get(methodKey);
        if (storedQuery == null) {
            storedQuery = storedQueryResolver.resolveQuery(context);
            storedQuery = storedQueryDecorator.decorate(context, storedQuery);
            queries.put(methodKey, storedQuery);
        }
        return storedQuery;
    }

    private <E, RT> StoredQuery<E, RT> findStoreQuery(MethodInvocationContext<?, ?> context,
                                                      StoredQuery.OperationType operationType) {
        RepositoryMethodKey methodKey = new RepositoryMethodKey(context.getTarget(), context.getExecutableMethod());
        StoredQueryKey key = new StoredQueryKey(methodKey, operationType);
        StoredQuery<E, RT> storedQuery = operationQueries.get(key);
        if (storedQuery == null) {
            storedQuery = storedQueryResolver.resolveQuery(context, operationType);
            storedQuery = storedQueryDecorator.decorate(context, storedQuery);
            operationQueries.put(key, storedQuery);
        }
        return storedQuery;
    }

    /**
     * Prepares a query for the given context.
     *
     * @param methodKey The method key
     * @param context   The context
     * @return The query
     */
    @NonNull
    protected final PreparedQuery<?, Number> prepareCountQuery(RepositoryMethodKey methodKey, @NonNull MethodInvocationContext<T, R> context) {
        StoredQuery storedQuery = countQueries.get(methodKey);
        if (storedQuery == null) {
            storedQuery = storedQueryResolver.resolveCountQuery(context);
            storedQuery = storedQueryDecorator.decorate(context, storedQuery);
            countQueries.put(methodKey, storedQuery);
        }

        Pageable pageable = storedQuery.hasPageable() ? getPageable(context) : Pageable.UNPAGED;
        //noinspection unchecked
        PreparedQuery<?, Number> preparedQuery = preparedQueryResolver.resolveCountQuery(context, storedQuery, pageable);
        return preparedQueryDecorator.decorate(preparedQuery);
    }

    /**
     * Obtains the root entity or throws an exception if it is not available.
     *
     * @param context The context
     * @param <E>     The entity type
     * @return The root entity type
     * @throws IllegalStateException If the root entity is unavailable
     */
    @NonNull
    protected <E> Class<E> getRequiredRootEntity(MethodInvocationContext context) {
        Class aClass = context.classValue(DataMethod.NAME, DataMethod.META_MEMBER_ROOT_ENTITY).orElse(null);
        if (aClass != null) {
            return aClass;
        } else {
            final AnnotationValue<Annotation> ann = context.getDeclaredAnnotation(DataMethod.NAME);
            if (ann != null) {
                aClass = ann.classValue(DataMethod.META_MEMBER_ROOT_ENTITY).orElse(null);
                if (aClass != null) {
                    return aClass;
                }
            }

            throw new IllegalStateException("No root entity present in method");
        }
    }

    /**
     * Retrieve an entity parameter value in role.
     *
     * @param context The context
     * @param type    The type
     * @param <RT>    The generic type
     * @return An result
     */
    protected <RT> RT getEntityParameter(MethodInvocationContext<?, ?> context, @NonNull Class<RT> type) {
        return getRequiredParameterInRole(context, TypeRole.ENTITY, type);
    }

    /**
     * Retrieve an entities parameter value in role.
     *
     * @param context The context
     * @param type    The type
     * @param <RT>    The generic type
     * @return An result
     */
    protected <RT> Iterable<RT> getEntitiesParameter(MethodInvocationContext<?, ?> context, @NonNull Class<RT> type) {
        return getRequiredParameterInRole(context, TypeRole.ENTITIES, Iterable.class);
    }

    /**
     * Whether a query was generated and returns entities. Such a query of a method with an entity is about the row of
     * that entity, while one that the user wrote can be about any number of rows.
     *
     * @param preparedQuery The query
     * @return true if it was generated and returns entities
     * @since 5.3.0
     */
    protected final boolean isGeneratedForEntity(PreparedQuery<?, ?> preparedQuery) {
        return !preparedQuery.isRawQuery() && preparedQuery.getResultType() == preparedQuery.getRootEntity();
    }

    /**
     * Find an entity parameter value in role.
     *
     * @param context The context
     * @param type    The type
     * @param <RT>    The generic type
     * @return An result
     */
    protected <RT> Optional<RT> findEntityParameter(MethodInvocationContext<?, ?> context, @NonNull Class<RT> type) {
        return getParameterInRole(context, TypeRole.ENTITY, type);
    }

    /**
     * Fid an entities parameter value in role.
     *
     * @param context The context
     * @param type    The type
     * @param <RT>    The generic type
     * @return An result
     */
    protected <RT> Optional<Iterable<RT>> findEntitiesParameter(MethodInvocationContext<?, ?> context, @NonNull Class<RT> type) {
        Optional parameterInRole = getParameterInRole(context, TypeRole.ENTITIES, Iterable.class);
        return (Optional<Iterable<RT>>) parameterInRole;
    }

    /**
     * Retrieve a parameter in the given role for the given type.
     *
     * @param context The context
     * @param role    The role
     * @param type    The type
     * @param <RT>    The generic type
     * @return An result
     */
    protected <RT> RT getRequiredParameterInRole(MethodInvocationContext<?, ?> context, @NonNull String role, @NonNull Class<RT> type) {
        return getParameterInRole(context, role, type).orElseThrow(() -> new IllegalStateException("Cannot find parameter with role: " + role));
    }

    /**
     * Retrieve a parameter in the given role for the given type.
     *
     * @param context The context
     * @param role    The role
     * @param type    The type
     * @param <RT>    The generic type
     * @return An optional result
     */
    protected <RT> Optional<RT> getParameterInRole(MethodInvocationContext<?, ?> context, @NonNull String role, @NonNull Class<RT> type) {
        return DefaultPreparedQuery.getParameterInRole(role, type, context, conversionService);
    }

    /**
     * Retrieve a parameter in the given role for the given type.
     *
     * @param context The context
     * @param role    The role
     * @param type    The type
     * @param <RT>    The generic type
     * @return An optional result
     */
    protected <RT> Optional<RT> getParameterInRole(MethodInvocationContext<?, ?> context, @NonNull String role, @NonNull Argument<RT> type) {
        return DefaultPreparedQuery.getParameterInRole(role, type, context, conversionService);
    }

    /**
     * Retrieve a parameter in the given role for the given type.
     *
     * @param context The context
     * @param role    The role
     * @param type    The type
     * @param <RT>    The generic type
     * @return An optional result
     */
    @NonNull
    protected <RT> List<RT> getParametersInRole(@NonNull MethodInvocationContext<?, ?> context, @NonNull String role, @NonNull Class<RT> type) {
        return DefaultPreparedQuery.getParametersInRole(role, type, context, conversionService);
    }

    /**
     * Retrieve a parameter in the given role for the given type.
     *
     * @param context The context
     * @param role    The role
     * @param type    The type
     * @param <RT>    The generic type
     * @return An optional result
     */
    @NonNull
    protected <RT> List<RT> getParametersInRole(@NonNull MethodInvocationContext<?, ?> context, @NonNull String role, @NonNull Argument<RT> type) {
        return DefaultPreparedQuery.getParametersInRole(role, type, context, conversionService);
    }

    /**
     * Check the return role from the method context.
     *
     * @param context The method context
     * @param role          The role
     * @param type          The type
     * @return The optional parameter
     */
    protected boolean hasReturnTypeInRole(@NonNull MethodInvocationContext<?, ?> context,
                                          @NonNull String role,
                                          @NonNull Class<?> type) {
        return DefaultPreparedQuery.hasReturnTypeInRole(role, type, context, conversionService);
    }

    /**
     * Resolves the {@link Pageable} for the given context.
     *
     * @param context The pageable
     * @return The pageable or null
     */
    @NonNull
    protected Pageable getPageable(MethodInvocationContext<?, ?> context) {
        Pageable pageable = getPageableInRole(context);
        if (pageable == null) {
            pageable = Pageable.UNPAGED;
            int limit = context.intValue(DataMethod.NAME, META_MEMBER_PAGE_SIZE)
                .orElseGet(() -> context.intValue(DataMethod.NAME, META_MEMBER_LIMIT).orElse(-1));
            if (limit > 0) {
                pageable = Pageable.from(0, limit);
            }
        }
        if (pageable.getMode() == Pageable.Mode.OFFSET && hasReturnTypeInRole(context, TypeRole.CURSORED_PAGE, CursoredPage.class)) {
            if (pageable.getOffset() != 0) {
                throw new IllegalStateException("Cursored page cannot be requested with an offset pageable");
            }
            boolean requestTotal = pageable.getOffset() == 0;
            pageable = CursoredPageable.from(pageable.getSize(), pageable.getSort());
            if (!requestTotal) {
                pageable = pageable.withoutTotal();
            }

        }
        Pageable finalPageable = pageable;
        List<Sort> sorts = getParametersInRole(context, TypeRole.SORT, Sort.class);
        List<Sort.Order> orders = sorts.stream()
            .filter(sort -> finalPageable != sort)
            .flatMap(s -> s.getOrderBy().stream())
            .toList();
        if (!orders.isEmpty()) {
            pageable = pageable.orders(orders);
        }
        return pageable;
    }

    /**
     * Resolves the {@link Pageable} for the given context.
     *
     * @param context The context
     * @return The pageable or null
     */
    @Nullable
    protected Pageable getPageableInRole(MethodInvocationContext<?, ?> context) {
        return getParameterInRole(context, TypeRole.PAGEABLE, Pageable.class).orElse(null);
    }

    /**
     * Resolves the offset.
     *
     * @param context The context
     * @return The offset or -1
     * @since 4.10
     */
    protected int getOffset(MethodInvocationContext<?, ?> context) {
        return context.intValue(DataMethod.class, META_MEMBER_OFFSET).orElse(-1);
    }

    /**
     * Resolves the limit.
     *
     * @param context The context
     * @return The limit or -1
     * @since 4.10
     */
    protected int getLimit(MethodInvocationContext<?, ?> context) {
        return context.intValue(DataMethod.class, META_MEMBER_LIMIT).orElse(-1);
    }

    private StoredQuery.OperationType resolveInsertOperationType(MethodInvocationContext<?, ?> context) {
        return switch (getDataMethodOperationType(context)) {
            case INSERT_RETURNING -> StoredQuery.OperationType.INSERT_RETURNING;
            default -> StoredQuery.OperationType.INSERT;
        };
    }

    private StoredQuery.OperationType resolveUpdateOperationType(MethodInvocationContext<?, ?> context) {
        return switch (getDataMethodOperationType(context)) {
            case UPDATE_RETURNING, INSERT_RETURNING -> StoredQuery.OperationType.UPDATE_RETURNING;
            case UPSERT -> StoredQuery.OperationType.UPSERT;
            default -> StoredQuery.OperationType.UPDATE;
        };
    }

    private DataMethod.OperationType getDataMethodOperationType(MethodInvocationContext<?, ?> context) {
        return context.enumValue(DataMethod.NAME, DataMethod.META_MEMBER_OPERATION_TYPE, DataMethod.OperationType.class)
            .orElse(DataMethod.OperationType.QUERY);
    }

    /**
     * Whether the entity has a non-null identity value.
     *
     * @param context The method invocation context
     * @param entity  The entity instance
     * @return True if the entity has an ID value
     */
    protected final boolean hasEntityId(MethodInvocationContext<?, ?> context, Object entity) {
        Class<Object> rootEntity = getRequiredRootEntity(context);
        RuntimePersistentEntity<Object> persistentEntity = operations.getEntity(rootEntity);
        return entityIdentityPresenceChecker.hasIdentity(persistentEntity, entity);
    }

    /**
     * Whether the entity should be updated instead of inserted.
     *
     * @param context The method invocation context
     * @param entity  The entity instance
     * @return True if the entity has enough state to use the update query
     */
    protected final boolean isEntityUpdateCandidate(MethodInvocationContext<?, ?> context, Object entity) {
        Class<Object> rootEntity = getRequiredRootEntity(context);
        RuntimePersistentEntity<Object> persistentEntity = operations.getEntity(rootEntity);
        if (!entityIdentityPresenceChecker.hasIdentity(persistentEntity, entity)) {
            return false;
        }
        return entityIdentityPresenceChecker.hasGeneratedIdentity(persistentEntity);
    }

    /**
     * @return Whether save methods should always perform insert operations.
     */
    protected final boolean isSaveAsInsert() {
        return saveAsInsert;
    }

    /**
     * @return Whether save should fall back to update when insert detects an existing assigned-ID entity.
     */
    protected final boolean isSaveAssignedIdFallbackToUpdate() {
        return saveAssignedIdFallbackToUpdate;
    }

    /**
     * Resolve whether save should insert or update the entity.
     *
     * @param context The method invocation context
     * @param entity  The entity instance
     * @return The selected save operation
     */
    protected final SaveOperation resolveSaveOperation(MethodInvocationContext<?, ?> context, Object entity) {
        if (!isEntityUpdateCandidate(context, entity)) {
            if (isSaveUpdateFallbackCandidate(context, entity)) {
                return SaveOperation.INSERT_WITH_UPDATE_FALLBACK;
            }
            return SaveOperation.INSERT;
        }
        return SaveOperation.UPDATE;
    }

    private boolean isSaveUpdateFallbackCandidate(MethodInvocationContext<?, ?> context, Object entity) {
        if (!isSaveAssignedIdFallbackToUpdate()) {
            return false;
        }
        RuntimePersistentEntity<Object> persistentEntity = operations.getEntity(getRequiredRootEntity(context));
        if (persistentEntity.hasVersion()) {
            return false;
        }
        return entityIdentityPresenceChecker.hasNonGeneratedNonNegativeIdentity(persistentEntity, entity);
    }

    /**
     * Persists a new entity, or updates an entity that already has an identity.
     *
     * @param context The method invocation context
     * @param entity  The entity
     * @param <E>     The entity type
     * @return The persisted or updated entity
     */
    protected final <E> E persistOrUpdate(MethodInvocationContext<T, ?> context, E entity) {
        if (isSaveAsInsert()) {
            return operations.persist(getInsertOperation(context, entity));
        }
        return switch (resolveSaveOperation(context, entity)) {
            case INSERT -> operations.persist(getInsertOperation(context, entity));
            case INSERT_WITH_UPDATE_FALLBACK -> persistWithUpdateFallback(context, entity);
            case UPDATE -> operations.update(getUpdateOperation(context, entity));
        };
    }

    /**
     * Persists the entity and falls back to update when the configured exception conversion identifies
     * that the insert failed because the entity already exists.
     *
     * @param context The method invocation context
     * @param entity  The entity
     * @param <E>     The entity type
     * @return The persisted or updated entity
     */
    protected final <E> E persistWithUpdateFallback(MethodInvocationContext<T, ?> context, E entity) {
        try {
            return operations.persist(getInsertOperation(context, entity));
        } catch (RuntimeException e) {
            if (isEntityExistsException(context, e)) {
                return operations.update(getUpdateOperation(context, entity));
            }
            throw e;
        }
    }

    protected final boolean isEntityExistsException(MethodInvocationContext<?, ?> context, RuntimeException exception) {
        Exception converted = convertException(context, exception);
        return converted instanceof EntityExistsException
            || hasExceptionName(converted, "jakarta.data.exceptions.EntityExistsException")
            || hasExceptionName(converted, "jakarta.persistence.EntityExistsException")
            || isUniqueConstraintException(converted);
    }

    private Exception convertException(MethodInvocationContext<?, ?> context, RuntimeException exception) {
        Class<ExceptionConverter> exceptionConverterClass = context.classValue(ConvertException.class).orElse(null);
        if (exceptionConverterClass == null) {
            return exception;
        }
        Collection<ExceptionConverter> exceptionConverters = operations.getApplicationContext().getBeansOfType(exceptionConverterClass);
        Exception converted = exception;
        for (ExceptionConverter exceptionConverter : exceptionConverters) {
            try {
                converted = exceptionConverter.convert(converted);
            } catch (RuntimeException e) {
                converted = e;
            }
        }
        return converted;
    }

    private boolean hasExceptionName(Throwable throwable, String exceptionName) {
        Throwable cause = throwable;
        while (cause != null) {
            if (cause.getClass().getName().equals(exceptionName)) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private boolean isUniqueConstraintException(Throwable throwable) {
        Throwable cause = throwable;
        while (cause != null) {
            String message = cause.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase(Locale.ENGLISH);
                if (normalized.contains("unique index")
                    || normalized.contains("unique constraint")
                    || normalized.contains("primary key violation")
                    || normalized.contains("duplicate key")
                    || normalized.contains("duplicate entry")) {
                    return true;
                }
            }
            cause = cause.getCause();
        }
        return false;
    }

    protected final Throwable unwrapCompletionException(Throwable throwable) {
        Throwable cause = throwable;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    protected final RuntimeException propagate(Throwable throwable) {
        Throwable cause = unwrapCompletionException(throwable);
        if (cause instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        return new CompletionException(cause);
    }

    /**
     * Looks up the entity to persist from the execution context, or throws an exception.
     *
     * @param context The context
     * @return The entity
     */
    @NonNull
    protected Object getRequiredEntity(MethodInvocationContext<T, ?> context) {
        String entityParam = context.stringValue(DataMethod.NAME, TypeRole.ENTITY)
                .orElseThrow(() -> new IllegalStateException("No entity parameter specified"));

        Object o = context.getParameterValueMap().get(entityParam);
        if (o == null) {
            throw new IllegalArgumentException("Entity argument cannot be null");
        }
        return o;
    }

    /**
     * Instantiate the given entity for the given parameter values.
     *
     * @param rootEntity      The entity
     * @param parameterValues The parameter values
     * @return The entity
     * @throws IllegalArgumentException if the entity cannot be instantiated due to an illegal argument
     */
    @NonNull
    protected Object instantiateEntity(@NonNull Class<?> rootEntity, @NonNull Map<String, Object> parameterValues) {
        RuntimePersistentEntity<?> entity = operations.getEntity(rootEntity);
        BeanIntrospection<?> introspection = entity.getIntrospection();
        Argument<?>[] constructorArguments = introspection.getConstructorArguments();
        Object instance;
        if (ArrayUtils.isNotEmpty(constructorArguments)) {

            Object[] arguments = new Object[constructorArguments.length];
            boolean strictNullable = true;
            for (int i = 0; i < constructorArguments.length; i++) {
                Argument<?> argument = constructorArguments[i];

                String argumentName = argument.getName();
                Object v = parameterValues.get(argumentName);
                AnnotationMetadata argMetadata = argument.getAnnotationMetadata();
                if (v == null && !PersistentProperty.isNullableMetadata(argMetadata)) {
                    PersistentProperty prop = entity.getPropertyByName(argumentName);
                    if (prop == null || prop.isRequired()) {
                        throw new IllegalArgumentException("Argument [" + argumentName + "] cannot be null");
                    } else {
                        // If Optional or AutoGenerated or AutoPopulated with null value
                        // is one of fields, then we shouldn't force strict nullability check
                        strictNullable = false;
                    }
                }
                arguments[i] = v;
            }
            instance = introspection.instantiate(strictNullable, arguments);
        } else {
            instance = introspection.instantiate();
        }

        Collection<? extends PersistentProperty> persistentProperties = entity.getPersistentProperties();
        if (entity.hasIdentity()) {
            setProperty(introspection, instance, entity.getIdentity(), parameterValues);
        }
        if (entity.hasCompositeIdentity()) {
            for (PersistentProperty compositeIdentity : entity.getCompositeIdentity()) {
                setProperty(introspection, instance, compositeIdentity, parameterValues);
            }
        }
        for (PersistentProperty prop : persistentProperties) {
            setProperty(introspection, instance, prop, parameterValues);
        }
        return instance;
    }

    /**
     * Get the paged query for the given context.
     *
     * @param context The context
     * @param <E>     The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> PagedQuery<E> getPagedQuery(@NonNull MethodInvocationContext context) {
        return pagedQueryResolver.resolveQuery(context, getRequiredRootEntity(context), getPageable(context));
    }

    /**
     * Get the insert batch operation for the given context.
     *
     * @param context  The context
     * @param iterable The iterable
     * @param <E>      The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> InsertBatchOperation<E> getInsertBatchOperation(@NonNull MethodInvocationContext context, @NonNull Iterable<E> iterable) {
        Class<E> rootEntity = getRequiredRootEntity(context);
        return getInsertBatchOperation(context, rootEntity, iterable);
    }

    /**
     * Get the insert batch operation for the given context.
     *
     * @param <E>        The entity type
     * @param context    The context
     * @param rootEntity The root entity
     * @param iterable   The iterable
     * @return The paged query
     */
    @NonNull
    protected <E> InsertBatchOperation<E> getInsertBatchOperation(@NonNull MethodInvocationContext context, Class<E> rootEntity, @NonNull Iterable<E> iterable) {
        return new DefaultInsertBatchOperation<>(context, rootEntity, iterable, resolveInsertOperationType(context));
    }

    /**
     * Get the batch operation for the given context.
     *
     * @param context The context
     * @param <E>     The entity type
     * @return The paged query
     */
    @SuppressWarnings("unchecked")
    @NonNull
    protected <E> InsertOperation<E> getInsertOperation(@NonNull MethodInvocationContext context) {
        E o = (E) getRequiredEntity(context);
        return new DefaultInsertOperation<>(context, o, resolveInsertOperationType(context));
    }

    /**
     * Get the batch operation for the given context.
     *
     * @param context The context
     * @param <E>     The entity type
     * @return The paged query
     */
    @SuppressWarnings("unchecked")
    @NonNull
    protected <E> UpdateOperation<E> getUpdateOperation(@NonNull MethodInvocationContext<T, ?> context) {
        return getUpdateOperation(context, (E) getRequiredEntity(context));
    }

    /**
     * Get the batch operation for the given context.
     *
     * @param context The context
     * @param entity  The entity instance
     * @param <E>     The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> UpdateOperation<E> getUpdateOperation(@NonNull MethodInvocationContext<T, ?> context, E entity) {
        return new DefaultUpdateOperation<>(context, entity, resolveUpdateOperationType(context));
    }

    /**
     * Get the update all batch operation for the given context.
     *
     * @param <E>        The entity type
     * @param rootEntity The root entitry
     * @param context    The context
     * @param iterable   The iterable
     * @return The paged query
     */
    @NonNull
    protected <E> UpdateBatchOperation<E> getUpdateAllBatchOperation(@NonNull MethodInvocationContext<T, ?> context, Class<E> rootEntity, @NonNull Iterable<E> iterable) {
        return new DefaultUpdateBatchOperation<>(context, rootEntity, iterable, resolveUpdateOperationType(context));
    }

    /**
     * Get the delete operation for the given context.
     *
     * @param context The context
     * @param entity  The entity
     * @param <E>     The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> DeleteOperation<E> getDeleteOperation(@NonNull MethodInvocationContext<T, ?> context, @NonNull E entity) {
        return new DefaultDeleteOperation<>(context, entity, StoredQuery.OperationType.DELETE);
    }

    /**
     * Get the delete operation for the given context.
     *
     * @param context The context
     * @param entity  The entity
     * @param <E>     The entity type
     * @param <K>     The result type
     * @return The paged query
     */
    @NonNull
    @Experimental
    protected <E, K> DeleteReturningOperation<E, K> getDeleteReturningOperation(@NonNull MethodInvocationContext<T, ?> context, @NonNull E entity) {
        return new DefaultDeleteReturningOperation<>(context, entity);
    }

    /**
     * Get the delete all batch operation for the given context.
     *
     * @param context The context
     * @param <E>     The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> DeleteBatchOperation<E> getDeleteAllBatchOperation(@NonNull MethodInvocationContext<T, ?> context) {
        Class<E> rootEntity = getRequiredRootEntity(context);
        return new DefaultDeleteAllBatchOperation<>(context, rootEntity);
    }

    /**
     * Get the delete batch operation for the given context.
     *
     * @param context  The context
     * @param iterable The iterable
     * @param <E>      The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> DeleteBatchOperation<E> getDeleteBatchOperation(@NonNull MethodInvocationContext<T, ?> context, @NonNull Iterable<E> iterable) {
        Class<E> rootEntity = getRequiredRootEntity(context);
        return getDeleteBatchOperation(context, rootEntity, iterable);
    }

    /**
     * Get the delete returning batch operation for the given context.
     *
     * @param context  The context
     * @param iterable The iterable
     * @param <E>      The entity type
     * @param <K>      The result type
     * @return The paged query
     */
    @Experimental
    @NonNull
    protected <E, K> DeleteReturningBatchOperation<E, K> getDeleteReturningBatchOperation(@NonNull MethodInvocationContext<T, ?> context, @NonNull Iterable<E> iterable) {
        Class<E> rootEntity = getRequiredRootEntity(context);
        return new DefaultDeleteReturningBatchOperation<>(context, rootEntity, iterable);
    }

    /**
     * Get the delete batch operation for the given context.
     *
     * @param <E>        The entity type
     * @param context    The context
     * @param rootEntity The root entity
     * @param iterable   The iterable
     * @return The paged query
     */
    @NonNull
    protected <E> DeleteBatchOperation<E> getDeleteBatchOperation(@NonNull MethodInvocationContext<T, ?> context, Class<E> rootEntity, @NonNull Iterable<E> iterable) {
        return new DefaultDeleteBatchOperation<>(context, rootEntity, iterable);
    }

    /**
     * Get the batch operation for the given context.
     *
     * @param context The context
     * @param entity  The entity
     * @param <E>     The entity type
     * @return The paged query
     */
    @NonNull
    protected <E> InsertOperation<E> getInsertOperation(@NonNull MethodInvocationContext<T, ?> context, E entity) {
        return new DefaultInsertOperation<>(context, entity, resolveInsertOperationType(context));
    }

    /**
     * Validates null arguments ensuring no argument is null unless declared so.
     *
     * @param context The context
     */
    protected final void validateNullArguments(MethodInvocationContext<?, ?> context) {
        Object[] parameterValues = context.getParameterValues();
        for (int i = 0; i < parameterValues.length; i++) {
            Object o = parameterValues[i];
            if (o == null && !context.getArguments()[i].isNullable()) {
                throw new IllegalArgumentException("Argument [" + context.getArguments()[i].getName() + "] value is null and the method parameter is not declared as nullable");
            }
        }
    }

    /**
     * Count the items.
     *
     * @param iterable the iterable
     * @return the size
     */
    protected int count(Iterable<?> iterable) {
        if (iterable instanceof Collection<?> collection) {
            return collection.size();
        }
        Iterator<?> iterator = iterable.iterator();
        int i = 0;
        while (iterator.hasNext()) {
            i++;
            iterator.next();
        }
        return i;
    }

    /**
     * Is the type a number.
     *
     * @param type The type
     * @return True if is a number
     */
    protected boolean isNumber(@Nullable Class<?> type) {
        if (type == null) {
            return false;
        }
        if (type.isPrimitive()) {
            return ClassUtils.getPrimitiveType(type.getName()).map(aClass ->
                    Number.class.isAssignableFrom(ReflectionUtils.getWrapperType(aClass))
            ).orElse(false);
        }
        return Number.class.isAssignableFrom(type);
    }

    /**
     * Sets the property value for given persistent property of the {@link BeanIntrospection} if property
     * present in given parameter values and property not readonly or generated.
     *
     * @param introspection the bean introspection
     * @param instance the bean instance
     * @param prop the persistent property
     * @param parameterValues the parameter value map
     */
    private static void setProperty(BeanIntrospection<?> introspection, Object instance, PersistentProperty prop, Map<String, Object> parameterValues) {
        if (!prop.isReadOnly() && !prop.isGenerated()) {
            String propName = prop.getName();
            if (parameterValues.containsKey(propName)) {

                Object v = parameterValues.get(propName);
                if (v == null && !prop.isOptional()) {
                    throw new IllegalArgumentException("Argument [" + propName + "] cannot be null");
                }
                setBeanProperty(introspection, instance, propName, v);
            } else if (prop.isRequired()) {
                if (!hasPropertyValue(introspection, instance, propName)) {
                    throw new IllegalArgumentException("Argument [" + propName + "] cannot be null");
                }
            }
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void setBeanProperty(BeanIntrospection introspection, Object instance, String propName, Object value) {
        introspection.getProperty(propName)
            .ifPresent(property -> ((BeanProperty) property).convertAndSet(instance, value));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean hasPropertyValue(BeanIntrospection introspection, Object instance, String propName) {
        Optional<BeanProperty> property = introspection.getProperty(propName);
        return property.isPresent() && property.get().get(instance) != null;
    }

    private record StoredQueryKey(RepositoryMethodKey methodKey, StoredQuery.OperationType operationType) {
    }

    /**
     * Default implementation of {@link InsertOperation}.
     *
     * @param <E> The entity type
     */
    private final class DefaultInsertOperation<E> extends AbstractEntityOperation<E> implements InsertOperation<E> {
        private final E entity;

        DefaultInsertOperation(MethodInvocationContext<?, ?> method, E entity, StoredQuery.OperationType operationType) {
            super(method, (Class<E>) entity.getClass(), operationType);
            this.entity = entity;
        }

        @Override
        public E getEntity() {
            return entity;
        }

    }

    /**
     * Default implementation of {@link DeleteOperation}.
     *
     * @param <E> The entity type
     */
    private final class DefaultDeleteOperation<E> extends AbstractEntityInstanceOperation<E> implements DeleteOperation<E> {
        DefaultDeleteOperation(MethodInvocationContext<?, ?> method, E entity, StoredQuery.OperationType operationType) {
            super(method, entity, operationType);
        }
    }

    /**
     * Default implementation of {@link DeleteReturningOperation}.
     *
     * @param <E> The entity type
     * @param <K> The result type
     */
    private final class DefaultDeleteReturningOperation<E, K> extends AbstractEntityInstanceOperation<E> implements DeleteReturningOperation<E, K> {
        DefaultDeleteReturningOperation(MethodInvocationContext<?, ?> method, E entity) {
            super(method, entity, StoredQuery.OperationType.DELETE_RETURNING);
        }

        @Override
        @Nullable
        public StoredQuery<E, K> getStoredQuery() {
            return (StoredQuery<E, K>) super.getStoredQuery();
        }
    }

    /**
     * Default implementation of {@link DeleteReturningBatchOperation}.
     *
     * @param <E> The entity type
     * @param <K> The result type
     */
    private final class DefaultDeleteReturningBatchOperation<E, K> extends DefaultDeleteBatchOperation<E> implements DeleteReturningBatchOperation<E, K> {

        DefaultDeleteReturningBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity, Iterable<E> iterable) {
            super(method, rootEntity, iterable, StoredQuery.OperationType.DELETE_RETURNING);
        }

        @Override
        @Nullable
        public StoredQuery<E, K> getStoredQuery() {
            return (StoredQuery<E, K>) super.getStoredQuery();
        }
    }

    /**
     * Default implementation of {@link UpdateOperation}.
     *
     * @param <E> The entity type
     */
    private final class DefaultUpdateOperation<E> extends AbstractEntityOperation<E> implements UpdateOperation<E> {
        private final E entity;

        DefaultUpdateOperation(MethodInvocationContext<?, ?> method, E entity, StoredQuery.OperationType operationType) {
            super(method, (Class<E>) entity.getClass(), operationType);
            this.entity = entity;
        }

        @Override
        public E getEntity() {
            return entity;
        }

    }

    private abstract sealed class AbstractEntityInstanceOperation<E> extends AbstractEntityOperation<E> implements EntityInstanceOperation<E> {
        private final E entity;

        AbstractEntityInstanceOperation(MethodInvocationContext<?, ?> method, E entity, StoredQuery.OperationType operationType) {
            super(method, (Class<E>) entity.getClass(), operationType);
            this.entity = entity;
        }

        @NonNull
        @Override
        public E getEntity() {
            return entity;
        }

    }

    private abstract sealed class AbstractEntityOperation<E> extends AbstractPreparedDataOperation<E> implements EntityOperation<E> {
        final MethodInvocationContext<?, ?> method;
        final Class<E> rootEntity;
        final StoredQuery.OperationType operationType;
        @Nullable
        StoredQuery<E, ?> storedQuery;

        AbstractEntityOperation(MethodInvocationContext<?, ?> method, Class<E> rootEntity, StoredQuery.OperationType operationType) {
            super((MethodInvocationContext<?, E>) method, new DefaultStoredDataOperation<>(method.getExecutableMethod()));
            this.method = method;
            this.rootEntity = rootEntity;
            this.operationType = operationType;
        }

        @Override
        @Nullable
        public StoredQuery<E, ?> getStoredQuery() {
            if (storedQuery == null) {
                String queryString = method.stringValue(Query.class).orElse(null);
                if (queryString == null) {
                    return null;
                }
                storedQuery = findStoreQuery(method, operationType);
            }
            return storedQuery;
        }

        @Override
        public <RT1> Optional<RT1> getParameterInRole(@NonNull String role, @NonNull Class<RT1> type) {
            return DefaultPreparedQuery.getParameterInRole(role, type, method, conversionService);
        }

        @Override
        public <RT> List<RT> getParametersInRole(String role, Class<RT> type) {
            return DefaultPreparedQuery.getParametersInRole(role, type, method, conversionService);
        }

        @NonNull
        @Override
        public Class<E> getRootEntity() {
            return rootEntity;
        }

        @NonNull
        @Override
        public Class<?> getRepositoryType() {
            return method.getTarget().getClass();
        }

        @NonNull
        @Override
        public String getName() {
            return method.getDeclaringType().getSimpleName() + "." + method.getMethodName();
        }

        @Override
        public InvocationContext<?, ?> getInvocationContext() {
            return method;
        }
    }

    /**
     * Default implementation of {@link InsertBatchOperation}.
     *
     * @param <E> The entity type
     */
    private final class DefaultInsertBatchOperation<E> extends DefaultBatchOperation<E> implements InsertBatchOperation<E> {
        DefaultInsertBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity, Iterable<E> iterable, StoredQuery.OperationType operationType) {
            super(method, rootEntity, iterable, operationType);
        }

        @Override
        public List<InsertOperation<E>> split() {
            List<InsertOperation<E>> inserts = new ArrayList<>(10);
            for (E e : iterable) {
                inserts.add(new DefaultInsertOperation<>(method, e, operationType));
            }
            return inserts;
        }
    }

    /**
     * Default implementation of {@link DeleteBatchOperation}.
     *
     * @param <E> The entity type
     */
    private final class DefaultDeleteAllBatchOperation<E> extends DefaultBatchOperation<E> implements DeleteBatchOperation<E> {

        DefaultDeleteAllBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity) {
            super(method, rootEntity, Collections.emptyList(), StoredQuery.OperationType.DELETE);
        }

        @Override
        public boolean all() {
            return true;
        }

        @Override
        public List<DeleteOperation<E>> split() {
            throw new IllegalStateException("Split is not supported for delete all operation!");
        }
    }

    /**
     * Default implementation of {@link DeleteBatchOperation}.
     *
     * @param <E> The entity type
     */
    private sealed class DefaultDeleteBatchOperation<E> extends DefaultBatchOperation<E> implements DeleteBatchOperation<E> {

        DefaultDeleteBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity, Iterable<E> iterable) {
            this(method, rootEntity, iterable, StoredQuery.OperationType.DELETE);
        }

        DefaultDeleteBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity, Iterable<E> iterable, StoredQuery.OperationType operationType) {
            super(method, rootEntity, iterable, operationType);
        }

        @Override
        public List<DeleteOperation<E>> split() {
            List<DeleteOperation<E>> deletes = new ArrayList<>(10);
            for (E e : iterable) {
                deletes.add(new DefaultDeleteOperation<>(method, e, operationType));
            }
            return deletes;
        }

    }

    /**
     * Default implementation of {@link UpdateBatchOperation}.
     *
     * @param <E> The entity type
     */
    private final class DefaultUpdateBatchOperation<E> extends DefaultBatchOperation<E> implements UpdateBatchOperation<E> {

        DefaultUpdateBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity, Iterable<E> iterable, StoredQuery.OperationType operationType) {
            super(method, rootEntity, iterable, operationType);
        }

        @Override
        public List<UpdateOperation<E>> split() {
            List<UpdateOperation<E>> updates = new ArrayList<>(10);
            for (E e : iterable) {
                updates.add(new DefaultUpdateOperation<>(method, e, operationType));
            }
            return updates;
        }

    }

    /**
     * Default implementation of {@link BatchOperation}.
     *
     * @param <E> The entity type
     */
    private sealed class DefaultBatchOperation<E> extends AbstractEntityOperation<E> implements BatchOperation<E> {
        final Iterable<E> iterable;

        DefaultBatchOperation(MethodInvocationContext<?, ?> method, @NonNull Class<E> rootEntity, Iterable<E> iterable, StoredQuery.OperationType operationType) {
            super(method, rootEntity, operationType);
            this.iterable = iterable;
        }

        @Override
        public Iterator<E> iterator() {
            return iterable.iterator();
        }

    }

}
