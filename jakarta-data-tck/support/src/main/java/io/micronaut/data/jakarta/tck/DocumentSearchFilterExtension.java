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
package io.micronaut.data.jakarta.tck;

import ee.jakarta.tck.data.standalone.entity.EntityTests;
import ee.jakarta.tck.data.standalone.entity.ExpressionTests;
import ee.jakarta.tck.data.standalone.entity.JakartaEventBuiltInRepositoryTest;
import ee.jakarta.tck.data.standalone.entity.JakartaEventCustomRepositoryTest;
import ee.jakarta.tck.data.standalone.entity.JakartaQueryUpdateTests;
import ee.jakarta.tck.data.standalone.entity.SortByExpressionTests;
import ee.jakarta.tck.data.standalone.persistence.stateful.StatefulPersistenceEntityTests;
import ee.jakarta.tck.data.standalone.persistence.stateless.NativeQueryTests;
import ee.jakarta.tck.data.standalone.persistence.stateless.PersistenceEntityTests;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Method;
import java.util.Map;

/**
 * Shared Jakarta Data TCK execution condition for document search stores (Elasticsearch and OpenSearch),
 * disabling only the TCK suites and tests whose underlying features document search stores do not offer.
 */
public abstract class DocumentSearchFilterExtension implements ExecutionCondition {

    private static final String UPDATE_QUERIES_UNSUPPORTED = "Update queries are not supported by document search stores";

    private static final Map<Class<?>, String> DISABLED_CLASSES = Map.of(
        StatefulPersistenceEntityTests.class, "Micronaut Data does not implement Jakarta Data stateful repositories",
        // Both deploy the Catalog repository, which uses jakarta.persistence.query.NativeQuery from Jakarta Persistence 4.0
        NativeQueryTests.class, "jakarta.persistence.query.NativeQuery requires Jakarta Persistence 4.0",
        PersistenceEntityTests.class, "jakarta.persistence.query.NativeQuery requires Jakarta Persistence 4.0",
        // Micronaut Data delivers lifecycle events to ApplicationEventListener beans rather than CDI observers
        JakartaEventBuiltInRepositoryTest.class, "Jakarta Data lifecycle events are observed via CDI",
        JakartaEventCustomRepositoryTest.class, "Jakarta Data lifecycle events are observed via CDI",
        JakartaQueryUpdateTests.class, UPDATE_QUERIES_UNSUPPORTED,
        ExpressionTests.class, "Functions such as LEFT, CONCAT, LENGTH and casts are not supported by document search stores",
        SortByExpressionTests.class, "Ordering by an expression is not supported by document search stores"
    );

    private static final Map<Class<?>, Map<String, String>> DISABLED_METHODS = Map.of(
        EntityTests.class, Map.of(
            "testUpdateQueryWithWhereClause", UPDATE_QUERIES_UNSUPPORTED,
            "testUpdateQueryWithoutWhereClause", UPDATE_QUERIES_UNSUPPORTED
        )
    );

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        Class<?> testClass = context.getTestClass().orElse(null);
        if (testClass == null) {
            return ConditionEvaluationResult.enabled("");
        }
        for (Map.Entry<Class<?>, String> disabled : DISABLED_CLASSES.entrySet()) {
            if (disabled.getKey().isAssignableFrom(testClass) || testClass.getEnclosingClass() == disabled.getKey()) {
                return ConditionEvaluationResult.disabled(disabled.getValue());
            }
        }
        String method = context.getTestMethod().map(Method::getName).orElse("");
        String reason = DISABLED_METHODS.getOrDefault(testClass, Map.of()).get(method);
        return reason == null ? ConditionEvaluationResult.enabled("") : ConditionEvaluationResult.disabled(reason);
    }
}
