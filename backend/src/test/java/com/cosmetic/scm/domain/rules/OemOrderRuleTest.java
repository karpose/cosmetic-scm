package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.cosmetic.scm.domain.FactoryReply;
import com.cosmetic.scm.domain.rules.OemOrderRule.ReplyState;

class OemOrderRuleTest {

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    @Test
    void approvalStartsExactlyAtTheLine() {
        assertThat(OemOrderRule.needsApproval(n("1000"), null)).isFalse();
        assertThat(OemOrderRule.needsApproval(n("999"), n("1000"))).isFalse();
        assertThat(OemOrderRule.needsApproval(n("1000.0000"), n("1000"))).isTrue();
        assertThat(OemOrderRule.needsApproval(n("1"), BigDecimal.ZERO)).isTrue();
    }

    @Test
    void onlyIncreasesReachingTheLineNeedApproval() {
        assertThat(OemOrderRule.increaseNeedsApproval(n("900"), n("1000"), n("1000"))).isTrue();
        assertThat(OemOrderRule.increaseNeedsApproval(n("1200"), n("1300"), n("1000"))).isTrue();
        assertThat(OemOrderRule.increaseNeedsApproval(n("1200"), n("1100"), n("1000"))).isFalse();
        assertThat(OemOrderRule.increaseNeedsApproval(n("1200"), n("1200.0"), n("1000"))).isFalse();
        assertThat(OemOrderRule.increaseNeedsApproval(n("800"), n("900"), n("1000"))).isFalse();
    }

    @Test
    void plannedQtyCannotGoBelowWhatIsDone() {
        assertThat(OemOrderRule.qtyProblem(n("5"), null)).isEmpty();
        assertThat(OemOrderRule.qtyProblem(n("5"), n("5.0000"))).isEmpty();
        assertThat(OemOrderRule.qtyProblem(n("4"), n("5"))).hasValueSatisfying(m -> assertThat(m).contains("已经完工 5", "结束委托单"));
    }

    @Test
    void aReplyOnlyCountsForItsOwnRevision() {
        assertThat(OemOrderRule.reply(1, null, null, false)).isEqualTo(ReplyState.WAITING);
        assertThat(OemOrderRule.reply(1, FactoryReply.CONFIRMED, 1, false)).isEqualTo(ReplyState.CONFIRMED);
        assertThat(OemOrderRule.reply(2, FactoryReply.CONFIRMED, 1, false)).isEqualTo(ReplyState.WAITING);
        assertThat(OemOrderRule.reply(2, FactoryReply.DISPUTED, 2, false)).isEqualTo(ReplyState.DISPUTED);
        assertThat(OemOrderRule.reply(2, FactoryReply.DISPUTED, 2, true)).isEqualTo(ReplyState.ANSWERED);
        // 改过单以后，旧版的异议不再拦发料
        assertThat(OemOrderRule.reply(3, FactoryReply.DISPUTED, 2, false)).isEqualTo(ReplyState.WAITING);
    }

    @Test
    void remindsAfterTwoFullDays() {
        LocalDate sent = LocalDate.of(2026, 12, 1);
        assertThat(OemOrderRule.replyOverdue(sent, sent.plusDays(2))).isFalse();
        assertThat(OemOrderRule.replyOverdue(sent, sent.plusDays(3))).isTrue();
    }
}
