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

import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.criteria.GraphPredicateVisitor;
import io.micronaut.data.graph.model.criteria.RelatedPredicate;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.jpa.criteria.IExpression;
import io.micronaut.data.model.jpa.criteria.IPredicate;
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ConjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.DisjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ExistsSubqueryPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.InPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.LikePredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.NegatedPredicate;
import io.micronaut.data.model.query.BindingParameter;
import io.micronaut.data.model.query.builder.QueryParameterBinding;
import io.micronaut.data.model.query.impl.AdvancedPredicateVisitor;
import jakarta.persistence.criteria.Expression;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;

/**
 * Renders Cypher {@code WHERE} predicates from JPA Criteria and {@code GraphCriteria} trees.
 *
 * @author graemerocher
 * @since 5.3.0
 */
final class CypherPredicateRenderer extends CypherQueryBuilder.ExpressionRenderer implements
    AdvancedPredicateVisitor<io.micronaut.data.model.PersistentPropertyPath>,
    GraphPredicateVisitor {

    private final CypherQueryBuilder builder;

    CypherPredicateRenderer(CypherQueryBuilder builder, CypherQueryBuilder.QueryState state, StringBuilder out) {
        builder.super(state, out);
        this.builder = builder;
    }

    @Override
    public void visit(RelatedPredicate<?, ?> predicate) {
        PersistentEntity entity = state.entity();
        String type = "";
        Direction direction = Direction.UNDIRECTED;
        PersistentEntity target = null;
        String relationship = predicate.getRelationship();
        if (relationship != null) {
            PersistentProperty property = entity.getPropertyByName(relationship);
            if (!(property instanceof Association association) || !GraphEntities.isRelationship(association)) {
                throw new IllegalArgumentException("Entity [" + entity.getName() + "] has no @Relationship property named [" + relationship + "]");
            }
            type = ":" + GraphEntities.escapeName(GraphEntities.relationshipType(association));
            direction = GraphEntities.direction(association);
            target = GraphEntities.targetNodeEntity(association);
        } else if (predicate.getTargetType() != null) {
            // Relationships of any type: the far node is of the entity the criterion names, not necessarily the root's
            Class<?> targetType = predicate.getTargetType();
            target = entity.getName().equals(targetType.getName()) ? entity : PersistentEntity.of(targetType);
        }
        String hops = "[" + type + (predicate.getMaxDepth() > 1 ? "*1.." + PathQueryDefinition.CRITERIA_DEPTH_TOKEN + predicate.getMaxDepth() : "") + "]";
        Expression<?> targetId = predicate.getTarget();
        if (targetId == null) {
            // The far node is of the entity the relationship leads to, as in a join on the same property
            String node = target != null ? "(" + builder.labelExpression(target) + ")" : "()";
            out.append(builder.existsPattern(relatedPattern(direction, hops, node), null));
            return;
        }
        if (target == null) {
            throw new IllegalArgumentException("A predicate on relationships of any type needs the entity of the node at the far end to match its identifier");
        }
        if (!target.hasIdentity()) {
            throw new IllegalArgumentException("Entity [" + target.getName() + "] has no identifier to match a related node by");
        }
        PersistentProperty identity = target.getIdentity();
        io.micronaut.data.model.PersistentPropertyPath idPath = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), identity);
        StringBuilder value = new StringBuilder();
        builder.new ExpressionRenderer(state, value).appendExpression(targetId, idPath);
        if (GraphEntities.isNativeId(identity)) {
            // A database identifier is not a property, so the node needs a variable and a condition
            String variable = state.nextRelatedVariable();
            String node = "(" + variable + builder.labelExpression(target) + ")";
            out.append(builder.existsPattern(relatedPattern(direction, hops, node), builder.identityExpression(identity, variable) + " = " + value));
        } else {
            String node = "(" + builder.labelExpression(target) + " {" + GraphEntities.escapeName(GraphEntities.propertyName(identity)) + ": " + value + "})";
            out.append(builder.existsPattern(relatedPattern(direction, hops, node), null));
        }
    }

    private String relatedPattern(Direction direction, String hops, String to) {
        return switch (direction) {
            case OUTGOING -> "(" + CypherQueryBuilder.ROOT + ")-" + hops + "->" + to;
            case INCOMING -> "(" + CypherQueryBuilder.ROOT + ")<-" + hops + "-" + to;
            case UNDIRECTED -> "(" + CypherQueryBuilder.ROOT + ")-" + hops + "-" + to;
        };
    }

    @Override
    public io.micronaut.data.model.PersistentPropertyPath getRequiredProperty(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
        return persistentPropertyPath.getPropertyPath();
    }

    private void visitBoolean(IExpression<Boolean> expression) {
        switch (expression) {
            case IPredicate predicate -> predicate.visitPredicate(this);
            case io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> property -> visitIsTrue(property);
            default -> throw new IllegalStateException("Unknown boolean expression: " + expression);
        }
    }

    private void visitJunction(Collection<? extends IExpression<Boolean>> predicates, String operator, String empty) {
        if (predicates.isEmpty()) {
            out.append(empty);
            return;
        }
        if (predicates.size() == 1) {
            visitBoolean(predicates.iterator().next());
            return;
        }
        out.append('(');
        Iterator<? extends IExpression<Boolean>> iterator = predicates.iterator();
        while (iterator.hasNext()) {
            visitBoolean(iterator.next());
            if (iterator.hasNext()) {
                out.append(operator);
            }
        }
        out.append(')');
    }

    @Override
    public void visit(ConjunctionPredicate conjunction) {
        visitJunction(conjunction.getPredicates(), CypherQueryBuilder.AND, "true");
    }

    @Override
    public void visit(DisjunctionPredicate disjunction) {
        visitJunction(disjunction.getPredicates(), " OR ", "false");
    }

    @Override
    public void visit(NegatedPredicate negate) {
        out.append(CypherQueryBuilder.NOT_OPEN);
        visitBoolean(negate.getNegated());
        out.append(')');
    }

    @Override
    public void visit(InPredicate<?> inPredicate) {
        visitIn(inPredicate.getExpression(), inPredicate.getValues(), false);
    }

    @Override
    public void visitIn(Expression<?> expression, Collection<?> values, boolean negated) {
        io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(expression);
        if (negated) {
            out.append(CypherQueryBuilder.NOT_OPEN);
        }
        appendExpression(expression, bound);
        out.append(" IN ");
        if (values.size() == 1 && values.iterator().next() instanceof BindingParameter bindingParameter) {
            appendParameter(bindingParameter, bound, bound);
        } else {
            out.append('[');
            Iterator<?> iterator = values.iterator();
            while (iterator.hasNext()) {
                Object value = iterator.next();
                if (value instanceof Expression<?> e) {
                    appendExpression(e, bound);
                } else {
                    out.append(builder.asLiteral(value));
                }
                if (iterator.hasNext()) {
                    out.append(", ");
                }
            }
            out.append(']');
        }
        if (negated) {
            out.append(')');
        }
    }

    private void appendComparison(Expression<?> left, String operator, Expression<?> right, boolean ignoreCase) {
        io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(left);
        if (bound == null) {
            bound = findPropertyPath(right);
        }
        if (ignoreCase) {
            out.append(CypherQueryBuilder.TO_LOWER);
            appendExpression(left, bound);
            out.append(')').append(operator).append(CypherQueryBuilder.TO_LOWER);
            appendExpression(right, bound);
            out.append(')');
        } else {
            appendExpression(left, bound);
            out.append(operator);
            appendExpression(right, bound);
        }
    }

    @Override
    public void visitIdEquals(Expression<?> expression) {
        PersistentEntity entity = state.entity();
        if (!entity.hasIdentity()) {
            throw new IllegalStateException("Entity [" + entity.getName() + "] has no identity");
        }
        io.micronaut.data.model.PersistentPropertyPath idPath = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), entity.getIdentity());
        out.append(builder.identityExpression(entity.getIdentity(), CypherQueryBuilder.ROOT)).append(" = ");
        appendExpression(expression, idPath);
    }

    @Override
    public void visitEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
        appendComparison(leftExpression, " = ", rightExpression, ignoreCase);
    }

    @Override
    public void visitNotEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
        appendComparison(leftExpression, " <> ", rightExpression, ignoreCase);
    }

    @Override
    public void visitGreaterThan(Expression<?> leftExpression, Expression<?> rightExpression) {
        appendComparison(leftExpression, " > ", rightExpression, false);
    }

    @Override
    public void visitGreaterThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
        appendComparison(leftExpression, " >= ", rightExpression, false);
    }

    @Override
    public void visitLessThan(Expression<?> leftExpression, Expression<?> rightExpression) {
        appendComparison(leftExpression, " < ", rightExpression, false);
    }

    @Override
    public void visitLessThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
        appendComparison(leftExpression, " <= ", rightExpression, false);
    }

    @Override
    public void visitStartsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
        appendComparison(leftExpression, " STARTS WITH ", expression, ignoreCase);
    }

    @Override
    public void visitEndsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
        appendComparison(leftExpression, " ENDS WITH ", expression, ignoreCase);
    }

    @Override
    public void visitContains(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
        appendComparison(leftExpression, " CONTAINS ", expression, ignoreCase);
    }

    @Override
    public void visitRegexp(Expression<?> leftExpression, Expression<?> expression) {
        appendComparison(leftExpression, " =~ ", expression, false);
    }

    @Override
    public void visitArrayContains(Expression<?> leftExpression, Expression<?> expression) {
        io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(leftExpression);
        appendExpression(expression, bound);
        out.append(" IN ");
        appendExpression(leftExpression, bound);
    }

    @Override
    public void visitInBetween(Expression<?> value, Expression<?> from, Expression<?> to, boolean negated) {
        if (negated) {
            out.append("NOT ");
        }
        out.append('(');
        appendComparison(value, " >= ", from, false);
        out.append(CypherQueryBuilder.AND);
        appendComparison(value, " <= ", to, false);
        out.append(')');
    }

    @Override
    public void visitIsNull(Expression<?> expression) {
        String pattern = relationshipExistsPattern(expression);
        if (pattern != null) {
            out.append("NOT ").append(pattern);
            return;
        }
        appendExpression(expression, null);
        out.append(" IS NULL");
    }

    @Override
    public void visitIsNotNull(Expression<?> expression) {
        String pattern = relationshipExistsPattern(expression);
        if (pattern != null) {
            out.append(pattern);
            return;
        }
        appendExpression(expression, null);
        out.append(" IS NOT NULL");
    }

    @Override
    public void visitIsTrue(Expression<?> expression) {
        appendExpression(expression, null);
        out.append(" = true");
    }

    @Override
    public void visitIsFalse(Expression<?> expression) {
        appendExpression(expression, null);
        out.append(" = false");
    }

    @Override
    public void visitIsEmpty(Expression<?> expression) {
        String pattern = relationshipExistsPattern(expression);
        if (pattern != null) {
            out.append("NOT ").append(pattern);
            return;
        }
        StringBuilder e = new StringBuilder();
        builder.new ExpressionRenderer(state, e).appendExpression(expression, null);
        out.append('(').append(e).append(" IS NULL OR size(").append(e).append(") = 0)");
    }

    @Override
    public void visitIsNotEmpty(Expression<?> expression) {
        String pattern = relationshipExistsPattern(expression);
        if (pattern != null) {
            out.append(pattern);
            return;
        }
        StringBuilder e = new StringBuilder();
        builder.new ExpressionRenderer(state, e).appendExpression(expression, null);
        out.append('(').append(e).append(" IS NOT NULL AND size(").append(e).append(") > 0)");
    }

    /**
     * A null or emptiness check on a relationship asks whether the node has any such relationship,
     * which is a pattern predicate rather than a property check.
     *
     * @param expression The expression
     * @return The pattern, or null if the expression is not a relationship
     */
    private @Nullable String relationshipExistsPattern(Expression<?> expression) {
        if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            io.micronaut.data.model.PersistentPropertyPath propertyPath = persistentPropertyPath.getPropertyPath();
            if (propertyPath.getProperty() instanceof Association association
                && !association.isEmbedded()
                && GraphEntities.isRelationship(association)) {
                String variable = state.resolveVariable(propertyPath.getAssociations());
                return GraphEntities.relationshipPattern(association, variable, null, "()");
            }
        }
        return null;
    }

    /**
     * Cypher has no {@code LIKE}: the pattern is matched as an anchored regular expression. A literal pattern
     * is translated when the query is built, one bound at runtime by {@link LikePatternConverter} at bind time.
     *
     * @param likePredicate The predicate
     */
    @Override
    public void visit(LikePredicate likePredicate) {
        Expression<String> expression = likePredicate.getExpression();
        io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(expression);
        Character escape = likeEscape(likePredicate.getEscapeChar());
        String flags = likePredicate.isCaseInsensitive() ? builder.caseInsensitiveLikeFlags() : "(?s)";
        if (likePredicate.isNegated()) {
            out.append(CypherQueryBuilder.NOT_OPEN);
        }
        appendExpression(expression, bound);
        out.append(" =~ ");
        Expression<String> pattern = likePredicate.getPattern();
        if (pattern instanceof LiteralExpression<?> literal) {
            out.append(builder.asLiteral(flags + builder.likeRegex(String.valueOf(literal.getValue()), escape)));
        } else if (pattern instanceof BindingParameter bindingParameter) {
            int index = state.pushParameter(bindingParameter, BindingParameter.BindingContext.create()
                    .incomingMethodParameterProperty(bound)
                    .outgoingQueryParameterProperty(bound),
                binding -> likeBinding(binding, escape));
            out.append('(').append(CypherFragments.quote(flags)).append(" + ").append(builder.parameterPlaceholder(index)).append(')');
        } else {
            throw new UnsupportedOperationException("Unsupported LIKE pattern: " + pattern);
        }
        if (likePredicate.isNegated()) {
            out.append(')');
        }
    }

    private QueryParameterBinding likeBinding(QueryParameterBinding binding, char escape) {
        if (binding.getValue() instanceof String pattern) {
            // A runtime literal: the pattern is known, so bind the regular expression in its place
            return new LikeParameterBinding(binding, builder.likeRegex(pattern, escape), null);
        }
        if (escape != LikePatternConverter.DEFAULT_ESCAPE) {
            throw new UnsupportedOperationException("A LIKE pattern bound as a method argument uses the escape character '\\', not '" + escape + "'");
        }
        return new LikeParameterBinding(binding, null, builder.likePatternConverter());
    }

    /**
     * The escape character is the one declared by the predicate, and {@code \\} otherwise, wherever the pattern
     * comes from.
     */
    private char likeEscape(@Nullable Expression<Character> escapeChar) {
        if (escapeChar == null) {
            return LikePatternConverter.DEFAULT_ESCAPE;
        }
        Object value = null;
        if (escapeChar instanceof LiteralExpression<?> literal) {
            value = literal.getValue();
        } else if (escapeChar instanceof BindingParameter bindingParameter) {
            // A runtime literal carries its value; the escape character is not a query parameter
            value = bindingParameter.bind(BindingParameter.BindingContext.create()).getValue();
        }
        if (value instanceof Character c) {
            return c;
        }
        if (value instanceof String s && !s.isEmpty()) {
            return s.charAt(0);
        }
        throw new UnsupportedOperationException("The escape character of a LIKE pattern must be a literal: the pattern is translated to a regular expression before the query runs");
    }

    @Override
    public void visit(ExistsSubqueryPredicate existsSubqueryPredicate) {
        throw new UnsupportedOperationException("Subqueries are not supported by graph repositories");
    }
}
