package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.cosmetic.scm.domain.rules.ExtLots.Lot;
import com.cosmetic.scm.domain.rules.ReportDiff.Facts;

/** 委托生产完工的几条规则：代采批号登记、和受托厂申报的差异、交付是否准时。 */
class OemCompletionRulesTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    private static final Map<Long, String> NEEDED = Map.of(1L, "甘油", 2L, "泵头");

    private static Lot lot(long item, String no, String qty) {
        return new Lot(item, no, new BigDecimal(qty));
    }

    @Test
    void everySourcedMaterialNeedsItsLots() {
        assertThat(ExtLots.problem(List.of(lot(1, "A", "3"), lot(1, "B", "2"), lot(2, "A", "100")), NEEDED)).isEmpty();
        assertThat(ExtLots.problem(List.of(), Map.of())).isEmpty();
        assertThat(ExtLots.problem(List.of(lot(1, "A", "3")), NEEDED)).hasValueSatisfying(m -> assertThat(m).contains("泵头"));
        // 前后空格不同也是同一个批号
        assertThat(ExtLots.problem(List.of(lot(1, "A", "3"), lot(1, " A ", "2"), lot(2, "C", "1")), NEEDED)).hasValueSatisfying(m -> assertThat(m).contains("甘油", "两行"));
        assertThat(ExtLots.problem(List.of(lot(9, "A", "3")), NEEDED)).hasValueSatisfying(m -> assertThat(m).contains("不属于这张单"));
    }

    @Test
    void sameContentInAnotherOrderIsNotADifference() {
        Facts reported = new Facts(new BigDecimal("100"), DAY, "F-1", List.of(lot(1, "A", "3"), lot(1, "B", "2")));
        Facts entered = new Facts(new BigDecimal("100.0000"), DAY, " F-1", List.of(lot(1, "B", "2.0"), lot(1, "A", "3.000")));
        assertThat(ReportDiff.between(reported, entered, NEEDED)).isEmpty();
    }

    @Test
    void eachDifferenceShowsBothValues() {
        Facts reported = new Facts(new BigDecimal("100"), DAY, "F-1", List.of(lot(1, "A", "10")));
        Facts entered = new Facts(new BigDecimal("98"), DAY.plusDays(1), null, List.of(lot(1, "A", "10"), lot(1, "B", "1"), lot(2, "C", "5")));
        assertThat(ReportDiff.between(reported, entered, NEEDED)).containsExactly(
                "实际产量申报 100，登记 98", "生产日期申报 2026-12-01，登记 2026-12-02", "成品批号申报 F-1，登记 没有填",
                "甘油 批号申报 A×10，登记 A×10、B×1", "泵头 批号申报 没有填，登记 C×5");
    }

    @Test
    void laterBatchesAndMaterialUsedAreCompared() {
        Facts more = new Facts(BigDecimal.TEN, DAY, "F-1", List.of(), Map.of(), true, Map.of("R-1", new BigDecimal("3.0")));
        assertThat(ReportDiff.between(more, new Facts(BigDecimal.TEN, DAY, "F-1", List.of(), Map.of(), true, Map.of("R-1", new BigDecimal("3"))), NEEDED)).isEmpty();
        assertThat(ReportDiff.between(more, new Facts(BigDecimal.TEN, DAY, "F-1", List.of(), Map.of(), true, Map.of("R-1", new BigDecimal("4"))), NEEDED))
                .containsExactly("本批用料申报 R-1×3，登记 R-1×4");
        // 有没有后续批次都不一样时，只写这一处
        assertThat(ReportDiff.between(more, new Facts(BigDecimal.TEN, DAY, "F-1", List.of()), NEEDED)).containsExactly("后续批次申报还有，登记没有了");
    }

    @Test
    void threeDaysOfGrace() {
        assertThat(DeliveryRule.onTime(DAY, DAY.plusDays(3))).isTrue();
        assertThat(DeliveryRule.onTime(DAY, DAY.plusDays(4))).isFalse();
        assertThat(DeliveryRule.daysLate(DAY, DAY.minusDays(5))).isZero();
        assertThat(DeliveryRule.daysLate(DAY, DAY.plusDays(4))).isEqualTo(4);
        assertThat(DeliveryRule.onTime(null, DAY)).isTrue();
    }
}
