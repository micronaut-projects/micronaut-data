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
package io.micronaut.data.graph.processor.visitors;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.annotation.AutoPopulated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.TenantId;
import io.micronaut.data.annotation.Transient;
import io.micronaut.data.graph.annotation.DynamicAttributes;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.annotation.RelationshipProperties;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.inject.visitor.TypeElementVisitor;
import io.micronaut.inject.visitor.VisitorContext;

/**
 * Rejects database-assigned identifiers of a primitive type. Such a property cannot be unset, and the value it starts
 * with is an identifier the database also assigns, so a new node could not be told from a saved one.
 *
 * <p>Also rejects {@code @DynamicAttributes} on a relationship entity, whose attributes would be written but not read,
 * and a node property stored under the name that versioned writes lock the node with, which they would remove.</p>
 *
 * <p>Also rejects a {@code @TenantId} property: saves, updates and deletes match a node by its identifier alone, so
 * they would not be restricted to the tenant. Graphs are separated by tenant with the multi-tenancy modes
 * {@code SCHEMA} and {@code DATASOURCE} instead.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class GraphIdentityVisitor implements TypeElementVisitor<Object, Object> {

    @Override
    public void visitClass(ClassElement element, VisitorContext context) {
        if (!element.hasStereotype(Node.class) && !element.hasStereotype(RelationshipProperties.class)) {
            return;
        }
        for (PropertyElement property : element.getBeanProperties()) {
            if (property.hasStereotype(TenantId.class)) {
                context.fail("@TenantId is not supported on graph entities, as saves, updates and deletes are not restricted to the tenant: "
                    + "use the multi-tenancy mode SCHEMA or DATASOURCE to keep a graph per tenant: " + property.getName(), property);
            }
            if (element.hasStereotype(RelationshipProperties.class) && property.hasAnnotation(DynamicAttributes.class)) {
                context.fail("@DynamicAttributes is not supported on a relationship entity: " + property.getName(), property);
            }
            // A transient property is not stored
            if (element.hasStereotype(Node.class)
                && !property.hasStereotype(Transient.class)
                && GraphEntities.LOCK_PROPERTY.equals(property.stringValue(MappedProperty.class).orElse(property.getName()))) {
                context.fail("Property name [" + GraphEntities.LOCK_PROPERTY + "] is reserved for locking a node during versioned writes, map the property to another name: " + property.getName(), property);
            }
            if (property.hasStereotype(Id.class)
                && property.hasStereotype(GeneratedValue.class)
                && !property.hasStereotype(AutoPopulated.class)
                && property.getType().isPrimitive()) {
                context.fail("A database-assigned identifier cannot be primitive, use " + wrapper(property.getType().getName()) + ": " + property.getName(), property);
            }
        }
    }

    private static String wrapper(String primitive) {
        return primitive.equals("int") ? "Integer" : Character.toUpperCase(primitive.charAt(0)) + primitive.substring(1);
    }

    @Override
    public VisitorKind getVisitorKind() {
        return VisitorKind.ISOLATING;
    }
}
