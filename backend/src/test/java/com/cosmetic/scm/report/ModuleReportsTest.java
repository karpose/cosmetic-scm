package com.cosmetic.scm.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.security.Capability;

/**
 * 模块自己注册的报表（ReportDefinition）：能导出、标题不变、key 重复启动就报错、声明的能力导出前会检查。
 * 多了一个测试用的报表 Bean，所以单独一个库。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-module-reports;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ModuleReportsTest {

    /** 从 ReportService 搬到各模块的报表和它们的标题，搬之前后用示例数据逐格比对过。 */
    private static final Map<String, String> MOVED = Map.of(
            "env-records", "温湿度记录",
            "env-excursions", "温湿度超限",
            "transport-records", "运输记录",
            "recall-drills", "召回演练",
            "retain-sites", "留样地点",
            "oem-supply-specs", "品牌供料验收标准",
            "oem-spec-acks", "验收标准确认记录",
            "oem-contracts", "委托生产合同",
            "oem-supervision", "受托生产监督",
            "batch-corrections", "批次信息更正");

    @TestConfiguration
    static class PricedReport {
        @Bean
        ReportDefinition testPricedReport() {
            return ReportDefinition.of("test-priced", Capability.VIEW_PURCHASE_PRICE,
                    (from, to) -> new ReportTable("测试金额报表", List.of("金额"), List.of(ReportTable.row("1.00"))));
        }
    }

    @Autowired
    private ReportService reports;

    @Autowired
    private List<ReportDefinition> definitions;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void movedReportsAreRegisteredAndExport() {
        as("ROLE_QA");
        assertThat(definitions).extracting(ReportDefinition::key).containsAll(MOVED.keySet());
        assertThat(reports.registeredReportKeys()).containsAll(MOVED.keySet());
        MOVED.forEach((key, title) -> {
            ReportService.Export e = reports.export(key, null, null);
            assertThat(e.fileName()).as(key).startsWith(title + "-");
            assertThat(e.content()).as(key).isNotEmpty();
        });
    }

    @Test
    void recordLedgersRequireReviewerRole() {
        Map.of("access-reviews", "账号权限复核记录", "backup-drills", "备份恢复演练记录").forEach((key, title) -> {
            assertThat(reports.reportCapabilities()).containsEntry(key, Capability.MANAGE_RECORDS);
            as("ROLE_QA");
            assertThatThrownBy(() -> reports.export(key, null, null)).isInstanceOf(BizException.class);
            as("ROLE_QSO");
            assertThat(reports.export(key, null, null).fileName()).startsWith(title + "-");
        });
    }

    @Test
    void moduleCapabilityIsCheckedBeforeExport() {
        assertThat(reports.reportCapabilities()).containsEntry("test-priced", Capability.VIEW_PURCHASE_PRICE);
        as("ROLE_QA");
        assertThatThrownBy(() -> reports.export("test-priced", null, null))
                .isInstanceOf(BizException.class)
                .hasMessage(ReportService.DENIED_MESSAGES.get(Capability.VIEW_PURCHASE_PRICE));
        as("ROLE_FINANCE");
        assertThat(reports.export("test-priced", null, null).fileName()).startsWith("测试金额报表-");
    }

    @Test
    void duplicateKeysFailAtStartup() {
        ReportDefinition a = ReportDefinition.of("x-report", (f, t) -> null);
        ReportDefinition b = ReportDefinition.of("x-report", (f, t) -> null);
        assertThatThrownBy(() -> ReportService.checkKeys(Set.of(), List.of(a, b)))
                .hasMessageContaining("报表 key 重复：x-report");
        assertThatThrownBy(() -> ReportService.checkKeys(Set.of("x-report"), List.of(a)))
                .hasMessageContaining("报表 key 重复：x-report");
        assertThatThrownBy(() -> ReportService.checkKeys(Set.of(), List.of(ReportDefinition.of(" ", (f, t) -> null))))
                .hasMessageContaining("不能为空");
        assertThatThrownBy(() -> ReportService.checkKeys(Set.of(), List.of(ReportDefinition.of("statements", (f, t) -> null))))
                .hasMessageContaining("REPORT_CAPABILITY");
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", null, role));
    }
}
