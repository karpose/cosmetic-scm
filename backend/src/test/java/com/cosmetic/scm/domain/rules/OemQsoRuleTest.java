package com.cosmetic.scm.domain.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.domain.rules.OemQsoRule.Status;
import com.cosmetic.scm.domain.rules.OemQsoRule.Term;
import org.junit.jupiter.api.Test;

class OemQsoRuleTest {
    private final LocalDate change = LocalDate.of(2026, 1, 1);
    private final List<Term> terms = List.of(new Term("作废", change.minusYears(2), null, true),
            new Term("甲", change.minusYears(1), change.minusDays(1), false),
            new Term(" Li ", change, null, false));

    @Test
    void inclusiveDatesAndVoid() {
        assertTrue(OemQsoRule.on(terms, change.minusYears(2)).isEmpty());
        assertEquals("甲", OemQsoRule.on(terms, change.minusDays(1)).orElseThrow());
        assertEquals(" Li ", OemQsoRule.on(terms, change).orElseThrow());
    }

    @Test
    void declarationAndReviewer() {
        assertEquals(Status.NOT_DECLARED, OemQsoRule.check(terms, false, "Li", change));
        assertEquals(Status.NOT_DECLARED, OemQsoRule.check(terms, true, " ", change));
        assertEquals(Status.NOT_DECLARED, OemQsoRule.check(terms, true, "Li", null));
        assertEquals(Status.NO_QSO, OemQsoRule.check(terms, true, "作废", change.minusYears(2)));
        assertEquals(Status.MISMATCH, OemQsoRule.check(terms, true, "甲", change));
        assertEquals(Status.OK, OemQsoRule.check(terms, true, "  lI", change.plusYears(1)));
    }
}
