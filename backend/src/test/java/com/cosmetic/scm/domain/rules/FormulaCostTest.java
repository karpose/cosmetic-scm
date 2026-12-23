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
    void addsMaterialsLossAndProcessingFee() {
        // 30 g 成品：1.5 g 烟酰胺 180 元/kg = 0.27，3 g 甘油 12 元/kg = 0.036，瓶子 2.5 元
        var r = FormulaCost.calculate(List.of(new Line(true, n("0.0015"), n("180")), new Line(true, n("0.003"), n("12")), new Line(false, n("1"), n("2.5"))),
                n("30"), n("5"), n("1.2"));
        assertThat(r.rawCost()).isEqualByComparingTo("0.306");
        assertThat(r.packCost()).isEqualByComparingTo("2.5");
        assertThat(r.materialCost()).isEqualByComparingTo("2.806");
        assertThat(r.lossCost()).isEqualByComparingTo("0.1403");
        assertThat(r.totalCost()).isEqualByComparingTo("4.1463");
        // 0.306 元 / 30 g = 10.20 元 / kg
        assertThat(r.rawPerKg()).isEqualByComparingTo("10.20");
        assertThat(r.sharePct()).usingElementComparator(BigDecimal::compareTo).containsExactly(n("9.6"), n("1.3"), n("89.1"));
        assertThat(r.complete()).isTrue();
    }

    @Test
    void missingPriceIsNotCountedAsFree() {
        var r = FormulaCost.calculate(List.of(new Line(true, n("0.001"), null), new Line(false, n("1"), n("2"))), n("30"), null, null);
        assertThat(r.complete()).isFalse();
        assertThat(r.amounts()).element(0).isNull();
        assertThat(r.totalCost()).isEqualByComparingTo("2");
        assertThat(r.rawPerKg()).isNull();
        // 只缺包材价时，料体成本仍然是准的
        var pack = FormulaCost.calculate(List.of(new Line(true, n("0.001"), n("60")), new Line(false, n("1"), null)), n("30"), null, null);
        assertThat(pack.complete()).isFalse();
        assertThat(pack.rawPerKg()).isEqualByComparingTo("2");
        assertThat(FormulaCost.calculate(List.of(), n("30"), null, null).complete()).isFalse();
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
