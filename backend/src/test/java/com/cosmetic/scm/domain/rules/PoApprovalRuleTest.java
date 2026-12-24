package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.domain.rules.PoApprovalRule.Level;
import com.cosmetic.scm.domain.rules.PoApprovalRule.Line;

import org.junit.jupiter.api.Test;

class PoApprovalRuleTest {

    private static final BigDecimal FROM = new BigDecimal("1000");
    private static final BigDecimal SENIOR = new BigDecimal("5000");

    private static Line line(String qty, String price) {
        return new Line(new BigDecimal(qty), price == null ? null : new BigDecimal(price));
    }

    @Test
    void amountDecidesWhoApproves() {
        assertThat(PoApprovalRule.forOrder(List.of(line("10", "99.99")), FROM, SENIOR)).isEqualTo(Level.NONE);
        // 正好等于审批线也要审批
        assertThat(PoApprovalRule.forOrder(List.of(line("10", "100")), FROM, SENIOR)).isEqualTo(Level.PEER);
        assertThat(PoApprovalRule.forOrder(List.of(line("10", "100"), line("40", "100")), FROM, SENIOR)).isEqualTo(Level.SENIOR);
        assertThat(PoApprovalRule.forOrder(List.of(line("1000", "1000")), null, null)).isEqualTo(Level.NONE);
        assertThat(PoApprovalRule.forOrder(List.of(line("1000", "1000")), FROM, null)).isEqualTo(Level.PEER);
    }

    @Test
    void missingPriceNeedsApprovalOnlyWhenLimitIsSet() {
        List<Line> lines = List.of(line("1", "1"), line("5", null));
        assertThat(PoApprovalRule.forOrder(lines, FROM, SENIOR)).isEqualTo(Level.PEER);
        assertThat(PoApprovalRule.forOrder(lines, null, null)).isEqualTo(Level.NONE);
        // 变更时改成 0 的行不需要单价
        assertThat(PoApprovalRule.unpriced(List.of(line("0", null)))).isFalse();
    }

    @Test
    void totalRoundsEachLineToCents() {
        assertThat(PoApprovalRule.total(List.of(line("1", "0.005"), line("1", "0.005")))).isEqualByComparingTo("0.02");
    }

    @Test
    void onlyIncreasesAboveTheLimitNeedApproval() {
        List<Line> small = List.of(line("5", "100"));
        List<Line> big = List.of(line("20", "100"));
        List<Line> bigger = List.of(line("21", "100"));
        assertThat(PoApprovalRule.increaseNeedsApproval(small, List.of(line("9", "100")), FROM, SENIOR)).isFalse();
        assertThat(PoApprovalRule.increaseNeedsApproval(small, big, FROM, SENIOR)).isTrue();
        assertThat(PoApprovalRule.increaseNeedsApproval(big, bigger, FROM, SENIOR)).isTrue();
        assertThat(PoApprovalRule.increaseNeedsApproval(bigger, big, FROM, SENIOR)).isFalse();
        assertThat(PoApprovalRule.crossesLine(small, big, FROM, SENIOR)).isTrue();
        assertThat(PoApprovalRule.crossesLine(big, bigger, FROM, SENIOR)).isFalse();
        assertThat(PoApprovalRule.crossesLine(big, List.of(line("50", "100")), FROM, SENIOR)).isTrue();
    }
}
