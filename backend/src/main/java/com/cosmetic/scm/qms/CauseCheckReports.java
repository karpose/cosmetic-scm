package com.cosmetic.scm.qms;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;
import java.util.stream.Collectors;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 导出报表 cause-checks：有因启动自查，按获知日期过滤。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class CauseCheckReports {

    private final CauseCheckService checks;

    @Bean
    ReportDefinition causeChecksExport() {
        return ReportDefinition.of("cause-checks", (from, to) -> new ReportTable("有因启动自查",
                List.of("编号", "启动原因", "获知日期", "文书或投诉编号", "原因说明", "产品", "批号", "关联投诉", "风险控制措施", "自查方案", "自查的方面", "发现的问题",
                        "质量安全评价", "整改措施", "CAPA", "状态", "提交人", "提交时间", "批准人", "批准时间", "报告法定代表人日期", "法定代表人", "反馈部门",
                        "报送截止日", "报送日期", "报送机构", "回执编号", "体系评估", "解除控制人", "解除控制时间", "作废原因"),
                checks.exportRows(from, to).stream().map(k -> row(k.checkNo(), k.causeLabel(), k.happenedOn(), k.causeRef(), k.reason(), k.itemName(),
                        k.batchNo(), k.complaints().stream().map(CauseCheckService.LinkedComplaint::complaintNo).collect(Collectors.joining("、")), k.controls(),
                        k.plan(), k.aspectLabels(), k.problems(), k.assessment(), k.measures(),
                        k.capas().stream().map(x -> x.capaNo() + "（" + x.statusLabel() + "）").collect(Collectors.joining("、")), k.statusLabel(), k.submittedBy(),
                        k.submittedAt(), k.approvedBy(), k.approvedAt(), k.repReportedOn(), k.repName(), k.feedback(), k.authorityDue(), k.authorityOn(),
                        k.authority(), k.authorityRef(), k.systemAssessment(), k.closedBy(), k.closedAt(), k.cancelReason())).toList()));
    }
}
