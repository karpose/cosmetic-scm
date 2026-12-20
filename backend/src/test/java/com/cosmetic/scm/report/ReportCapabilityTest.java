package com.cosmetic.scm.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 报表导出权限表里的 key 拼错了就等于把报表放开，这里核对。只读，不写数据。 */
@SpringBootTest
@ActiveProfiles("test")
class ReportCapabilityTest {

    @Autowired
    private ReportService reports;

    @Test
    void everyProtectedReportIsRegistered() {
        assertThat(reports.registeredReportKeys()).containsAll(ReportService.reportCapabilities().keySet());
    }

    @Test
    void everyCapabilityUsedHasDeniedMessage() {
        assertThat(ReportService.DENIED_MESSAGES.keySet()).containsAll(ReportService.reportCapabilities().values());
    }
}
