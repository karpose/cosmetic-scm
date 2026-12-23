package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** 健康检查有效期、质量安全负责人学时。 */
class StaffRulesTest {

    @Test
    void healthStateFollowsTheLatestCheck() {
        LocalDate until = LocalDate.of(2026, 12, 22);
        assertThat(StaffHealthRule.state(false, null, null, until)).isEqualTo(StaffHealthRule.State.NOT_REQUIRED);
        assertThat(StaffHealthRule.state(true, null, null, until)).isEqualTo(StaffHealthRule.State.MISSING);
        assertThat(StaffHealthRule.state(true, until, false, until.minusMonths(6))).isEqualTo(StaffHealthRule.State.UNFIT);
        assertThat(StaffHealthRule.state(true, until, true, until.minusDays(31))).isEqualTo(StaffHealthRule.State.OK);
        assertThat(StaffHealthRule.state(true, until, true, until.minusDays(30))).isEqualTo(StaffHealthRule.State.DUE_SOON);
        // 最后一天还有效
        assertThat(StaffHealthRule.state(true, until, true, until)).isEqualTo(StaffHealthRule.State.DUE_SOON);
        assertThat(StaffHealthRule.state(true, until, true, until.plusDays(1))).isEqualTo(StaffHealthRule.State.EXPIRED);
        assertThat(StaffHealthRule.latestValidUntil(LocalDate.of(2024, 2, 29))).isEqualTo(LocalDate.of(2025, 2, 28));
    }

    @Test
    void qsoNeedsFortyHoursAYear() {
        assertThat(QsoTrainingRule.shortage(new BigDecimal("39.5"))).isEqualByComparingTo("0.5");
        assertThat(QsoTrainingRule.shortage(new BigDecimal("40"))).isEqualByComparingTo("0");
        assertThat(QsoTrainingRule.shortage(new BigDecimal("60"))).isEqualByComparingTo("0");
        assertThat(QsoTrainingRule.remind(BigDecimal.ZERO, LocalDate.of(2026, 10, 1))).isFalse();
        assertThat(QsoTrainingRule.remind(BigDecimal.ZERO, LocalDate.of(2026, 10, 2))).isTrue();
        assertThat(QsoTrainingRule.remind(new BigDecimal("40"), LocalDate.of(2026, 12, 1))).isFalse();
        assertThat(QsoTrainingRule.lastFullYear(LocalDate.of(2026, 12, 30))).isEqualTo(2025);
        assertThat(QsoTrainingRule.lastFullYear(LocalDate.of(2026, 12, 31))).isEqualTo(2026);
    }
}
