package com.cosmetic.scm.qms;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（qso-reports）：质量安全负责人给法定代表人的书面报告、签收和作废，按报告日期过滤。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class QsoReports {

    private final QsoReportService reports;
    private final QsoEvaluationService evaluations;

    @Bean
    ReportDefinition qsoEvaluationsExport() {
        return ReportDefinition.of("qso-evaluations", Capability.VIEW_QSO_REPORT, (from, to) -> new ReportTable("质量安全负责人考核评估",
                List.of("编号", "质量安全负责人", "考核日期", "考核人", "履职能力", "履行职责情况", "当年培训学时", "结论", "采取的措施", "登记人", "登记时间", "作废原因", "作废人", "作废时间"),
                evaluations.exportRows(from, to).stream().map(e -> row(e.evalNo(), e.qsoName(), e.evaluatedOn(), e.evaluator(), e.ability(), e.performance(),
                        e.trainingHours(), e.qualified() ? "符合要求" : "不符合要求", e.measures(), e.createdBy(), e.createdAt(), e.voidReason(), e.voidedBy(),
                        e.voidedAt())).toList()));
    }

    @Bean
    ReportDefinition qsoReportsExport() {
        return ReportDefinition.of("qso-reports", Capability.VIEW_QSO_REPORT, (from, to) -> new ReportTable("质量管理体系运行报告",
                List.of("报告编号", "报告人", "报告期开始", "报告期结束", "报告日期", "系统统计", "体系运行情况", "问题和风险", "部门责任制评估", "意见建议",
                        "提交人", "提交时间", "状态", "签收日期", "签收人身份", "签收人", "批示意见", "签收方式", "签收登记人", "作废原因", "作废人", "作废时间"),
                reports.exportRows(from, to).stream().map(r -> row(r.reportNo(), r.qsoName(), r.periodFrom(), r.periodTo(), r.reportOn(),
                        String.join("；", r.systemFacts()), r.operation(), r.problems(), r.deptAssessment(), r.suggestions(), r.submittedBy(), r.submittedAt(),
                        r.stateLabel(), r.receivedOn(), r.receiverTitle(), r.receiverName(), r.receiverOpinion(),
                        r.receiptOnline() == null ? null : r.receiptOnline() ? "系统内签收" : "纸质签字", r.receivedBy(), r.voidReason(), r.voidedBy(),
                        r.voidedAt())).toList()));
    }
}
