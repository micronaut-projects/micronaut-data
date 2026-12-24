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
package io.micronaut.transaction.interceptor;

import io.micronaut.aop.InterceptPhase;
import io.micronaut.aop.InterceptedMethod;
import io.micronaut.aop.MethodInterceptor;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.aop.kotlin.KotlinInterceptedMethod;
import io.micronaut.context.BeanLocator;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.core.util.KotlinUtils;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.TransactionOperations;
import io.micronaut.transaction.TransactionOperationsRegistry;
import io.micronaut.transaction.annotation.OracleTransactional;
import io.micronaut.transaction.annotation.Transactional;
import io.micronaut.transaction.async.AsyncTransactionOperations;
import io.micronaut.transaction.async.AsyncUsingSyncTransactionOperations;
import io.micronaut.transaction.exceptions.TransactionUsageException;
import io.micronaut.transaction.kotlin.SuspendSynchronousTransactionInvoker;
import io.micronaut.transaction.reactive.ReactiveTransactionOperations;
import io.micronaut.transaction.reactive.ReactorReactiveTransactionOperations;
import io.micronaut.transaction.support.TransactionUtil;
import jakarta.inject.Singleton;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * Default implementation of {@link Transactional}. Forked from the reflection based code in Spring.
 *
 * @author graemerocher
 * @author Denis stepanov
 * @since 1.0
 */
@Singleton
@Internal
public final class TransactionalInterceptor implements MethodInterceptor<Object, Object> {

    private static final boolean SUSPEND_SUPPORT_PRESENT = KotlinUtils.KOTLIN_COROUTINES_SUPPORTED
        && ClassUtils.isPresent("kotlinx.coroutines.CancellableContinuation", TransactionalInterceptor.class.getClassLoader())
        && ClassUtils.isPresent("io.micronaut.core.async.propagation.KotlinCoroutinePropagation", TransactionalInterceptor.class.getClassLoader());
    // The name of TaskExecutors.BLOCKING
    private static final String BLOCKING_EXECUTOR = "blocking";

    private final Map<TenantExecutableMethod, TransactionInvocation> transactionInvocationMap = new ConcurrentHashMap<>(30);

    @NonNull
    private final TransactionOperationsRegistry transactionOperationsRegistry;
    @Nullable
    private final TransactionDataSourceTenantResolver tenantResolver;
    private final ConversionService conversionService;
    private final RecoverableTransactionExecutor recoverableTransactionExecutor;
    private final BeanLocator beanLocator;
    @Nullable
    private Object suspendInvoker;
    private volatile boolean suspendInvokerResolved;

    /**
     * Default constructor.
     *
     * @param transactionOperationsRegistry The {@link TransactionOperationsRegistry}
     * @param tenantResolver                The {@link TransactionDataSourceTenantResolver}
     * @param conversionService             The conversion service
     * @param beanLocator                   The bean locator
     */
    public TransactionalInterceptor(@NonNull TransactionOperationsRegistry transactionOperationsRegistry,
                                    @Nullable TransactionDataSourceTenantResolver tenantResolver,
                                    ConversionService conversionService,
                                    BeanLocator beanLocator) {
        this.transactionOperationsRegistry = transactionOperationsRegistry;
        this.tenantResolver = tenantResolver;
        this.conversionService = conversionService;
        this.recoverableTransactionExecutor = new RecoverableTransactionExecutor(beanLocator);
        this.beanLocator = beanLocator;
    }

    @Override
    public int getOrder() {
        return InterceptPhase.TRANSACTION.getPosition();
    }

    @Override
    @Nullable
    @SuppressWarnings("NullAway")
    public Object intercept(MethodInvocationContext<Object, Object> context) {
        @Nullable String tenantDataSourceName = resolveTenantDataSourceName();
        InterceptedMethod interceptedMethod = InterceptedMethod.of(context, conversionService);
        try {
            ExecutableMethod<Object, Object> executableMethod = context.getExecutableMethod();
            @Nullable String dataSource = resolveDataSourceName(tenantDataSourceName, executableMethod);
            TransactionInvocation<?> transactionInvocation = resolveTransactionInvocation(tenantDataSourceName, context, interceptedMethod, dataSource);
            validateOracleTransactionModes(context, transactionInvocation.definition);
            return switch (interceptedMethod.resultType()) {
                case PUBLISHER -> interceptPublisher(context, interceptedMethod, transactionInvocation);
                case COMPLETION_STAGE -> interceptCompletionStage(context, interceptedMethod, transactionInvocation);
                case SYNCHRONOUS -> interceptSynchronous(context, dataSource, transactionInvocation);
                default -> interceptedMethod.unsupported();
            };
        } catch (Exception e) {
            return interceptedMethod.handleException(e);
        }
    }

    private static void validateOracleTransactionModes(MethodInvocationContext<Object, Object> context,
                                                       TransactionDefinition definition) {
        OracleTransactional.Sessionless sessionlessMode = TransactionUtil.getOracleSessionlessMode(definition);
        if (sessionlessMode != null && context.getAnnotationMetadata().hasAnnotation(OracleTransactional.Recoverable.class)) {
            throw new TransactionUsageException(
                "Oracle sessionless transaction mode '" + sessionlessMode
                    + "' cannot be combined with @OracleTransactional.Recoverable"
            );
        }
    }

    @Nullable
    private String resolveTenantDataSourceName() {
        if (tenantResolver == null) {
            return null;
        }
        return tenantResolver.resolveTenantDataSourceName();
    }

    @Nullable
    private String resolveDataSourceName(@Nullable String tenantDataSourceName,
                                         ExecutableMethod<Object, Object> executableMethod) {
        if (tenantDataSourceName != null) {
            return tenantDataSourceName;
        }
        return executableMethod.stringValue(Transactional.class).orElse(null);
    }

    private TransactionInvocation<?> resolveTransactionInvocation(@Nullable String tenantDataSourceName,
                                                                  MethodInvocationContext<Object, Object> context,
                                                                  InterceptedMethod interceptedMethod,
                                                                  @Nullable String dataSource) {
        ExecutableMethod<Object, Object> executableMethod = context.getExecutableMethod();
        // Executable methods of different beans are equal when they inherit the same method, yet each bean can
        // declare its own transaction manager and definition: key by the target type, and only reuse an invocation
        // created from the same annotation metadata
        TenantExecutableMethod key = new TenantExecutableMethod(tenantDataSourceName, context.getTarget().getClass(), executableMethod);
        AnnotationMetadata annotationMetadata = executableMethod.getAnnotationMetadata();
        TransactionInvocation<?> transactionInvocation = transactionInvocationMap.get(key);
        if (transactionInvocation == null || transactionInvocation.annotationMetadata != annotationMetadata) {
            transactionInvocation = createTransactionInvocation(interceptedMethod, executableMethod, annotationMetadata, dataSource);
            transactionInvocationMap.put(key, transactionInvocation);
        }
        return transactionInvocation;
    }

    private TransactionInvocation<?> createTransactionInvocation(InterceptedMethod interceptedMethod,
                                                                 ExecutableMethod<Object, Object> executableMethod,
                                                                 AnnotationMetadata annotationMetadata,
                                                                 @Nullable String dataSource) {
        TransactionDefinition transactionDefinition = resolveTransactionDefinition(executableMethod);
        return switch (interceptedMethod.resultType()) {
            case PUBLISHER -> new TransactionInvocation<>(
                null,
                transactionOperationsRegistry.provideReactive(ReactiveTransactionOperations.class, dataSource),
                null,
                transactionDefinition,
                annotationMetadata
            );
            case COMPLETION_STAGE -> new TransactionInvocation<>(
                null,
                null,
                transactionOperationsRegistry.provideAsync(AsyncTransactionOperations.class, dataSource),
                transactionDefinition,
                annotationMetadata
            );
            default -> new TransactionInvocation<>(
                transactionOperationsRegistry.provideSynchronous(TransactionOperations.class, dataSource),
                null,
                null,
                transactionDefinition,
                annotationMetadata
            );
        };
    }

    @Nullable
    private Object interceptPublisher(MethodInvocationContext<Object, Object> context,
                                      InterceptedMethod interceptedMethod,
                                      TransactionInvocation<?> transactionInvocation) {
        TransactionDefinition definition = transactionInvocation.definition;
        ReactiveTransactionOperations<?> reactiveTransactionOperations = Objects.requireNonNull(transactionInvocation.reactiveTransactionOperations);
        if (reactiveTransactionOperations instanceof ReactorReactiveTransactionOperations<?> reactorTransactionOperations) {
            if (context.getReturnType().isSingleResult()) {
                return interceptedMethod.handleResult(
                    reactorTransactionOperations.withTransactionMono(definition, status -> Mono.from(interceptedMethod.interceptResultAsPublisher()))
                );
            }
            return interceptedMethod.handleResult(
                reactorTransactionOperations.withTransactionFlux(definition, status -> Flux.from(interceptedMethod.interceptResultAsPublisher()))
            );
        }
        return interceptedMethod.handleResult(
            reactiveTransactionOperations.withTransaction(definition, status -> interceptedMethod.interceptResultAsPublisher())
        );
    }

    @Nullable
    private Object interceptCompletionStage(MethodInvocationContext<Object, Object> context,
                                            InterceptedMethod interceptedMethod,
                                            TransactionInvocation<?> transactionInvocation) {
        TransactionDefinition definition = transactionInvocation.definition;
        AsyncTransactionOperations<?> asyncTransactionOperations = Objects.requireNonNull(transactionInvocation.asyncTransactionOperations);
        if (interceptedMethod instanceof KotlinInterceptedMethod
            && asyncTransactionOperations instanceof AsyncUsingSyncTransactionOperations<?> syncOperations
            && syncOperations.isPropagatedContextBound()) {
            Object invoker = suspendInvoker();
            if (invoker != null) {
                // Beginning can wait for a connection: the caller's threads may be needed to finish the transactions holding them
                return SuspendSupport.invoke(invoker, context, this, syncOperations, definition);
            }
        }
        return interceptedMethod.handleResult(
            asyncTransactionOperations.withTransaction(definition, status -> interceptedMethod.interceptResultAsCompletionStage())
        );
    }

    @Nullable
    private Object interceptSynchronous(MethodInvocationContext<Object, Object> context,
                                        @Nullable String dataSource,
                                        TransactionInvocation<?> transactionInvocation) {
        TransactionDefinition definition = transactionInvocation.definition;
        TransactionOperations<?> transactionManager = Objects.requireNonNull(transactionInvocation.transactionManager);
        if (context.getAnnotationMetadata().hasAnnotation(OracleTransactional.Recoverable.class)) {
            return recoverableTransactionExecutor.execute(
                transactionManager,
                definition,
                context,
                dataSource
            );
        }
        return transactionManager.<@Nullable Object>execute(definition, status -> context.proceed());
    }

    @Nullable
    private Object suspendInvoker() {
        if (!suspendInvokerResolved) {
            if (SUSPEND_SUPPORT_PRESENT) {
                suspendInvoker = beanLocator.findBean(ExecutorService.class, Qualifiers.byName(BLOCKING_EXECUTOR))
                    .map(SuspendSupport::invoker)
                    .orElse(null);
            }
            suspendInvokerResolved = true;
        }
        return suspendInvoker;
    }

    /**
     * @param executableMethod The method
     * @return The {@link TransactionDefinition}
     */
    private TransactionDefinition resolveTransactionDefinition(ExecutableMethod<Object, Object> executableMethod) {
        String name = executableMethod.stringValue(Transactional.class, "name")
            .orElseGet(() -> executableMethod.getDeclaringType().getSimpleName() + "." + executableMethod.getMethodName());
        TransactionDefinition definition = TransactionUtil.getTransactionDefinition(name, executableMethod);
        if (definition == TransactionDefinition.DEFAULT) {
            throw new IllegalStateException("No declared @Transactional annotation present");
        }
        return definition;
    }

    /**
     * Cached invocation associating a method with a definition a transaction manager.
     *
     * @param transactionManager            The transaction manager
     * @param reactiveTransactionOperations The reactive transaction manager
     * @param asyncTransactionOperations    The async transaction manager
     * @param definition                    The definition
     * @param annotationMetadata            The annotation metadata the invocation was created from
     * @param <C>                           connection type
     */
    private record TransactionInvocation<C>(@Nullable TransactionOperations<C> transactionManager,
                                            @Nullable ReactiveTransactionOperations<C> reactiveTransactionOperations,
                                            @Nullable AsyncTransactionOperations<C> asyncTransactionOperations,
                                            TransactionDefinition definition,
                                            AnnotationMetadata annotationMetadata) {

    }

    /**
     * Isolates the Kotlin classes, which may be missing from the classpath.
     */
    private static final class SuspendSupport {

        static Object invoker(ExecutorService executor) {
            return new SuspendSynchronousTransactionInvoker(executor);
        }

        @Nullable
        static Object invoke(Object invoker,
                             MethodInvocationContext<Object, Object> context,
                             TransactionalInterceptor interceptor,
                             AsyncUsingSyncTransactionOperations<?> operations,
                             TransactionDefinition definition) {
            return ((SuspendSynchronousTransactionInvoker) invoker).invoke(context, interceptor, operations, definition);
        }
    }

    private record TenantExecutableMethod(@Nullable String dataSource, Class<?> targetType, ExecutableMethod method) {
    }
}
