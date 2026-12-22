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

    @Test
    void yearInTheFilingNumberSettlesAllButLastYear() {
        assertThat(AnnualReportRule.requiredByNumber(2025, 2027)).isTrue();
        assertThat(AnnualReportRule.requiredByNumber(2026, 2027)).isNull();
        assertThat(AnnualReportRule.requiredByNumber(2027, 2027)).isFalse();
        assertThat(AnnualReportRule.requiredByNumber(2028, 2027)).isNull();
        assertThat(AnnualReportRule.requiredByNumber(null, 2027)).isNull();
    }

    @Test
    void readsTheYearOnlyFromWellFormedGeneralNumbers() {
        assertThat(FilingNumber.generalYear("粤G妆网备字2024000001")).isEqualTo(2024);
        assertThat(FilingNumber.generalYear(" 沪G妆网备字 2023012345 ")).isEqualTo(2023);
        assertThat(FilingNumber.generalYear("国妆网备进字（沪）2022000123")).isEqualTo(2022);
        assertThat(FilingNumber.generalYear("国妆网备进字(粤)2022000123")).isEqualTo(2022);
        assertThat(FilingNumber.generalYear("国妆网备制字沪2021000123")).isEqualTo(2021);
        assertThat(FilingNumber.generalYear("国妆特字20240001")).isNull();
        assertThat(FilingNumber.generalYear("示例备案编号-0001")).isNull();
        assertThat(FilingNumber.generalYear("粤G妆网备字0024000001")).isNull();
        assertThat(FilingNumber.generalYear(null)).isNull();
        assertThat(FilingNumber.isSpecial("国妆特进字20240001")).isTrue();
        assertThat(FilingNumber.isSpecial("粤G妆网备字2024000001")).isFalse();
    }
}
