package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class AnnualReportRuleTest {

    @Test
    void reportsOnceFiledForAYearByTheDeadline() {
        assertThat(AnnualReportRule.deadline(2027)).isEqualTo("2027-03-31");
        assertThat(AnnualReportRule.required(LocalDate.of(2026, 3, 31), 2027)).isTrue();
        assertThat(AnnualReportRule.required(LocalDate.of(2026, 4, 1), 2027)).isFalse();
        assertThat(AnnualReportRule.required(LocalDate.of(2026, 4, 1), 2028)).isTrue();
    }
}
