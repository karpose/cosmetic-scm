package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import com.cosmetic.scm.domain.rules.QsoReportRule.State;

import org.junit.jupiter.api.Test;

class QsoReportRuleTest {

    private static final LocalDate APPOINTED = LocalDate.of(2026, 1, 31);

    @Test
    void dueCountsFromLastReportOrTheLaterOfAppointmentAndActivation() {
        assertThat(QsoReportRule.due(null, APPOINTED, null, 6)).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(QsoReportRule.due(null, APPOINTED, LocalDate.of(2026, 5, 10), 6)).isEqualTo(LocalDate.of(2026, 11, 10));
        assertThat(QsoReportRule.due(null, APPOINTED, LocalDate.of(2026, 1, 1), 1)).isEqualTo(LocalDate.of(2026, 2, 28));
        // 换人后接着上一份报告算
        assertThat(QsoReportRule.due(LocalDate.of(2025, 12, 1), APPOINTED, APPOINTED, 6)).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThatThrownBy(() -> QsoReportRule.due(null, APPOINTED, null, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dueDayIsNotOverdue() {
        LocalDate due = LocalDate.of(2026, 7, 31);
        assertThat(QsoReportRule.state(due, due.minusDays(15))).isEqualTo(State.OK);
        assertThat(QsoReportRule.state(due, due.minusDays(14))).isEqualTo(State.DUE_SOON);
        assertThat(QsoReportRule.state(due, due)).isEqualTo(State.DUE_SOON);
        assertThat(QsoReportRule.state(due, due.plusDays(1))).isEqualTo(State.OVERDUE);
    }
}
