package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.domain.rules.FormulaCost.Line;

import org.junit.jupiter.api.Test;

class FormulaCostTest {

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    @Test
    void addsRawMaterials() {
        // 30 g 成品：1.5 g 烟酰胺 180 元/kg = 0.27，3 g 甘油 12 元/kg = 0.036
        var r = FormulaCost.calculate(List.of(new Line(n("0.0015"), n("180")), new Line(n("0.003"), n("12"))), n("30"));
        assertThat(r.rawCost()).isEqualByComparingTo("0.306");
        // 0.306 元 / 30 g = 10.20 元 / kg
        assertThat(r.rawPerKg()).isEqualByComparingTo("10.20");
        assertThat(r.sharePct()).usingElementComparator(BigDecimal::compareTo).containsExactly(n("88.2"), n("11.8"));
        assertThat(r.complete()).isTrue();
        assertThat(FormulaCost.calculate(List.of(new Line(n("1"), n("2"))), null).rawPerKg()).isNull();
    }

    @Test
    void missingPriceIsNotCountedAsFree() {
        var r = FormulaCost.calculate(List.of(new Line(n("0.001"), null), new Line(n("0.01"), n("200"))), n("30"));
        assertThat(r.complete()).isFalse();
        assertThat(r.amounts()).element(0).isNull();
        assertThat(r.rawCost()).isEqualByComparingTo("2");
        assertThat(r.rawPerKg()).isNull();
        assertThat(FormulaCost.calculate(List.of(), n("30")).complete()).isFalse();
    }

    @Test
    void convertsContentToQuantityPerPiece() {
        assertThat(FormulaCost.qtyFromPct(n("5"), n("30"), "kg")).isEqualByComparingTo("0.0015");
        assertThat(FormulaCost.qtyFromPct(n("5"), n("30"), "g")).isEqualByComparingTo("1.5");
        assertThat(FormulaCost.qtyFromPct(n("5"), n("30"), "mg")).isEqualByComparingTo("1500");
        assertThat(FormulaCost.qtyFromPct(n("5"), n("30"), "L")).isNull();
        assertThat(FormulaCost.qtyFromPct(n("5"), null, "kg")).isNull();
        // 不足 0.000001 kg
        assertThat(FormulaCost.qtyFromPct(n("0.001"), n("30"), "kg")).isEqualByComparingTo("0");
    }
}
