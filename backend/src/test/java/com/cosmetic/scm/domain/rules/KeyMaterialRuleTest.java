package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class KeyMaterialRuleTest {

    private static final LocalDate EXP = LocalDate.of(2027, 8, 31);

    @Test
    void theQuantityMustReachTheListedMinimum() {
        assertThat(KeyMaterialRule.enough(new BigDecimal("0.1000"), new BigDecimal("0.1"))).isTrue();
        assertThat(KeyMaterialRule.enough(new BigDecimal("0.0999"), new BigDecimal("0.1"))).isFalse();
        assertThat(KeyMaterialRule.enough(null, new BigDecimal("0.1"))).isFalse();
    }

    @Test
    void keptForSomeMonthsAfterExpiry() {
        assertThat(KeyMaterialRule.minUntil(EXP, 6)).isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(KeyMaterialRule.minUntil(EXP, 0)).isEqualTo(EXP);
        assertThat(KeyMaterialRule.minUntil(null, 6)).isNull();
    }

    @Test
    void aCorrectedExpiryMovesTheDateButNotAnExtendedOne() {
        LocalDate until = KeyMaterialRule.minUntil(EXP, 6);
        LocalDate earlier = EXP.minusMonths(3);
        LocalDate later = EXP.plusMonths(3);
        assertThat(KeyMaterialRule.corrected(until, EXP, earlier, 6)).isEqualTo(earlier.plusMonths(6));
        assertThat(KeyMaterialRule.corrected(until, EXP, later, 6)).isEqualTo(later.plusMonths(6));
        // 登记时多留了一年：有效期改早不提前，改晚到超过它才跟着变
        LocalDate extended = until.plusYears(1);
        assertThat(KeyMaterialRule.corrected(extended, EXP, earlier, 6)).isEqualTo(extended);
        assertThat(KeyMaterialRule.corrected(extended, EXP, EXP.plusYears(2), 6)).isEqualTo(EXP.plusYears(2).plusMonths(6));
        // 登记时没有有效期、手填的日期不提前
        assertThat(KeyMaterialRule.corrected(extended, null, earlier, 6)).isEqualTo(extended);
    }
}
