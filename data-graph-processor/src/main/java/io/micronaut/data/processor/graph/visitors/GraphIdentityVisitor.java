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
package io.micronaut.data.processor.graph.visitors;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.annotation.AutoPopulated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.TenantId;
import io.micronaut.data.annotation.Transient;
import io.micronaut.data.graph.annotation.DynamicAttributes;
import io.micronaut.data.graph.annotation.DynamicRelationships;
import io.micronaut.data.graph.annotation.Labels;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.annotation.Relationship;
import io.micronaut.data.graph.annotation.RelationshipProperties;
import io.micronaut.data.graph.annotation.TargetNode;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.Element;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.inject.visitor.TypeElementVisitor;
import io.micronaut.inject.visitor.VisitorContext;

import java.lang.annotation.Annotation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * <p>Also rejects a relationship entity without a {@code @TargetNode}, more than one {@code @DynamicAttributes},
 * {@code @DynamicRelationships} or {@code @Labels} property on an entity, and node labels and relationship types
 * that cannot appear in a query.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class GraphIdentityVisitor implements TypeElementVisitor<Object, Object> {

    private static final List<Class<? extends Annotation>> SINGLE_PER_ENTITY = List.of(DynamicAttributes.class, DynamicRelationships.class, Labels.class);

    @Override
    public Set<String> getSupportedAnnotationNames() {
        return Set.of(Node.class.getName(), RelationshipProperties.class.getName());
    }

    @Override
    public void visitClass(ClassElement element, VisitorContext context) {
        if (!element.hasStereotype(Node.class) && !element.hasStereotype(RelationshipProperties.class)) {
            return;
        }
        checkLabels(element, context);
        boolean targetNode = false;
        Map<Class<? extends Annotation>, PropertyElement> singles = new HashMap<>();
        for (PropertyElement property : element.getBeanProperties()) {
            targetNode |= property.hasStereotype(TargetNode.class);
            checkSingle(property, singles, context);
            checkRelationshipType(property, context);
            checkProperty(element, property, context);
        }
        if (element.hasStereotype(RelationshipProperties.class) && !targetNode) {
            context.fail("A @RelationshipProperties entity must declare the node at the other end of the relationship with @TargetNode: " + element.getName(), element);
        }
    }

    private static void checkProperty(ClassElement element, PropertyElement property, VisitorContext context) {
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

    private static void checkSingle(PropertyElement property, Map<Class<? extends Annotation>, PropertyElement> singles, VisitorContext context) {
        for (Class<? extends Annotation> annotation : SINGLE_PER_ENTITY) {
            if (property.hasAnnotation(annotation)) {
                PropertyElement previous = singles.putIfAbsent(annotation, property);
                if (previous != null) {
                    context.fail("Only one property of an entity can be annotated with @" + annotation.getSimpleName()
                        + ", found [" + previous.getName() + "] and [" + property.getName() + "]", property);
                }
            }
        }
    }

    private static void checkLabels(ClassElement element, VisitorContext context) {
        if (!element.hasStereotype(Node.class)) {
            return;
        }
        for (String label : element.stringValues(Node.class, "labels")) {
            requireName(label, element, context);
        }
        element.stringValue(Node.class).filter(name -> !name.isEmpty()).ifPresent(name -> requireName(name, element, context));
    }

    private static void checkRelationshipType(PropertyElement property, VisitorContext context) {
        if (property.hasAnnotation(Relationship.class)) {
            property.stringValue(Relationship.class, "type")
                .or(() -> property.stringValue(Relationship.class))
                .filter(type -> !type.isEmpty())
                .ifPresent(type -> requireName(type, property, context));
        }
    }

    private static void requireName(String name, Element element, VisitorContext context) {
        try {
            GraphEntities.requireName(name);
        } catch (IllegalArgumentException e) {
            context.fail(String.valueOf(e.getMessage()), element);
        }
    }

    static String wrapper(String primitive) {
        return switch (primitive) {
            case "int" -> "Integer";
            case "char" -> "Character";
            default -> Character.toUpperCase(primitive.charAt(0)) + primitive.substring(1);
        };
    }

    @Override
    public VisitorKind getVisitorKind() {
        return VisitorKind.ISOLATING;
    }
}
