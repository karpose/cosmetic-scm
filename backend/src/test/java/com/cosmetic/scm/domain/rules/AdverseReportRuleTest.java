package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import com.cosmetic.scm.domain.Severity;

import org.junit.jupiter.api.Test;

/** 期限按国家药监局 2022 年第 16 号公告第二十三、二十六条。 */
class AdverseReportRuleTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    @Test
    void reportWithin30Or15Or3Days() {
        assertThat(AdverseReportRule.deadline(DAY, Severity.NORMAL)).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(AdverseReportRule.deadline(DAY, Severity.SERIOUS)).isEqualTo(LocalDate.of(2026, 12, 16));
        assertThat(AdverseReportRule.deadline(DAY, Severity.SOCIAL)).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    void selfCheckReportWithin20Or10Days() {
        assertThat(AdverseReportRule.analysisDeadline(DAY, Severity.NORMAL)).isNull();
        assertThat(AdverseReportRule.analysisDeadline(DAY, Severity.SERIOUS)).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(AdverseReportRule.analysisDeadline(DAY, Severity.SOCIAL)).isEqualTo(LocalDate.of(2026, 12, 11));
    }
}
