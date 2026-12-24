package com.cosmetic.scm.domain.rules;

import static com.cosmetic.scm.domain.rules.PriceRaiseRule.withinFree;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.domain.RaiseFreeMode;
import com.cosmetic.scm.domain.rules.PriceRaiseRule.Line;

import org.junit.jupiter.api.Test;

class PriceRaiseRuleTest {

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    private static Line line(String qty, String price, String reference) {
        return new Line(n(qty), price == null ? null : n(price), reference == null ? null : n(reference));
    }

    /** 基准 1000 + 500；第一行多付 20，第二行低 50 不抵扣，没有基准价和没录单价的不计。 */
    private final List<Line> order = List.of(line("100", "10.2", "10"), line("50", "9", "10"), line("5", "999", null), line("5", null, "8"));

    @Test
    void excessAddsUpRaisedLinesWithoutOffsettingLowerOnes() {
        assertThat(PriceRaiseRule.excess(order)).isEqualByComparingTo("20");
    }

    @Test
    void amountLimitIsForTheWholeOrderAndInclusive() {
        assertThat(withinFree(order, RaiseFreeMode.AMOUNT, n("20"))).isTrue();
        assertThat(withinFree(order, RaiseFreeMode.AMOUNT, n("19.99"))).isFalse();
    }

    @Test
    void percentageIsOfTheReferenceAmountOfTheWholeOrder() {
        List<Line> two = List.of(line("100", "10.3", "10"), line("50", "10", "10"));
        assertThat(withinFree(two, RaiseFreeMode.PCT, n("2"))).isTrue();
        assertThat(withinFree(two, RaiseFreeMode.PCT, n("1.99"))).isFalse();
    }

    @Test
    void nothingIsFreeByDefault() {
        assertThat(withinFree(order, RaiseFreeMode.NONE, BigDecimal.ZERO)).isFalse();
        assertThat(withinFree(List.of(line("1", "10", "10")), RaiseFreeMode.NONE, BigDecimal.ZERO)).isTrue();
    }
}
