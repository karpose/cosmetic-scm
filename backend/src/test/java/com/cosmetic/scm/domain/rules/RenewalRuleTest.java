package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import com.cosmetic.scm.domain.rules.RenewalRule.State;

import org.junit.jupiter.api.Test;

class RenewalRuleTest {

    /** 2027-06-30 是周三。前 30 个工作日是整 6 周，前 90 个是整 18 周。 */
    private static final LocalDate EXPIRY = LocalDate.of(2027, 6, 30);

    @Test
    void windowRunsFromNinetyToThirtyWorkdaysBeforeExpiry() {
        assertThat(RenewalRule.window(EXPIRY)).isEqualTo(new RenewalRule.Window(EXPIRY.minusWeeks(18), EXPIRY.minusWeeks(6)));
        // 到期日是周日：前一个工作日是周五
        assertThat(RenewalRule.minusWorkdays(LocalDate.of(2027, 7, 4), 1)).isEqualTo(LocalDate.of(2027, 7, 2));
    }

    @Test
    void stateFollowsTheWindow() {
        LocalDate opens = EXPIRY.minusWeeks(18);
        LocalDate closes = EXPIRY.minusWeeks(6);
        assertThat(RenewalRule.state(EXPIRY, opens.minusDays(1))).isEqualTo(State.EARLY);
        assertThat(RenewalRule.state(EXPIRY, opens)).isEqualTo(State.OPEN);
        assertThat(RenewalRule.state(EXPIRY, closes.minusWeeks(2).minusDays(1))).isEqualTo(State.OPEN);
        // 截止前 10 个工作日起按紧急提醒，留出法定节假日的余量；截止当天还能提出
        assertThat(RenewalRule.state(EXPIRY, closes.minusWeeks(2))).isEqualTo(State.URGENT);
        assertThat(RenewalRule.state(EXPIRY, closes)).isEqualTo(State.URGENT);
        assertThat(RenewalRule.state(EXPIRY, closes.plusDays(1))).isEqualTo(State.MISSED);
        assertThat(RenewalRule.state(EXPIRY, EXPIRY)).isEqualTo(State.MISSED);
        assertThat(RenewalRule.state(EXPIRY, EXPIRY.plusDays(1))).isEqualTo(State.EXPIRED);
    }
}
