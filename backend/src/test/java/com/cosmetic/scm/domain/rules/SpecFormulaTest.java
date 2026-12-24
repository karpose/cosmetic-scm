package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SpecFormulaTest {

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void scalesByNetContent() {
        assertThat(SpecFormula.scale(d("0.0015"), d("30"), d("50"))).isEqualByComparingTo("0.0025");
        assertThat(SpecFormula.scale(d("0.001"), d("30"), d("50"))).isEqualByComparingTo("0.001667");
    }

    @Test
    void roundingIsNotADifferenceButChangedContentIs() {
        Map<Long, BigDecimal> main = Map.of(1L, d("0.001"), 2L, d("0.000003"));
        // 0.001667、0.000005：手工少写一位、舍入差一格都算一致
        assertThat(SpecFormula.diff(main, d("30"), Map.of(1L, d("0.00167"), 2L, d("0.000006")), d("50"))).isEmpty();
        assertThat(SpecFormula.diff(main, d("30"), Map.of(1L, d("0.0017"), 2L, d("0.000005")), d("50")))
                .containsExactly(new SpecFormula.Diff(1L, d("0.001667"), d("0.0017")));
    }

    @Test
    void missingAndExtraMaterials() {
        assertThat(SpecFormula.diff(Map.of(1L, d("1")), d("10"), Map.of(2L, d("1")), d("10")))
                .containsExactlyInAnyOrder(new SpecFormula.Diff(1L, d("1.000000"), null), new SpecFormula.Diff(2L, null, d("1")));
    }
}
