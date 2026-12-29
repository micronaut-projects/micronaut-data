package io.micronaut.data.model.jpa.criteria.impl;

import io.micronaut.data.model.jpa.criteria.IExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression;
import io.micronaut.data.model.jpa.criteria.impl.predicate.BinaryPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ConjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.DisjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.PredicateBinaryOp;
import jakarta.persistence.criteria.Predicate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class CriteriaUtilsNormalizeRestrictionTest {

    private static BinaryPredicate predicate(int value) {
        return new BinaryPredicate(new LiteralExpression<>(value), new LiteralExpression<>(value), PredicateBinaryOp.EQUALS);
    }

    @Test
    void disjunctionWithManyPredicatesIsKeptAsIs() {
        DisjunctionPredicate disjunction = new DisjunctionPredicate(List.<IExpression<Boolean>>of(predicate(1), predicate(2)));

        assertSame(disjunction, CriteriaUtils.normalizeRestriction(disjunction));
    }

    @Test
    void conjunctionWithManyPredicatesIsKeptAsIs() {
        ConjunctionPredicate conjunction = new ConjunctionPredicate(List.<IExpression<Boolean>>of(predicate(1), predicate(2)));

        assertSame(conjunction, CriteriaUtils.normalizeRestriction(conjunction));
    }

    @Test
    void singlePredicateDisjunctionIsUnwrapped() {
        BinaryPredicate predicate = predicate(1);

        Predicate normalized = CriteriaUtils.normalizeRestriction(new DisjunctionPredicate(List.<IExpression<Boolean>>of(predicate)));

        ConjunctionPredicate conjunction = assertInstanceOf(ConjunctionPredicate.class, normalized);
        assertEquals(List.of(predicate), List.copyOf(conjunction.getPredicates()));
    }

    @Test
    void emptyConjunctionIsRemoved() {
        assertNull(CriteriaUtils.normalizeRestriction(new ConjunctionPredicate(List.of())));
    }
}
