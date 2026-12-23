package com.cosmetic.scm.complaint;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 导出报表 adverse-records（不良反应监测记录，第二十四条要求的内容）和 vigilance-staff（投诉处理和监测人员）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class ComplaintReports {

    private final ComplaintService complaints;
    private final VigilanceStaffService staff;

    @Bean
    ReportDefinition adverseRecordsExport() {
        return ReportDefinition.of("adverse-records", Capability.VIEW_ADVERSE_PERSON, (from, to) -> new ReportTable("不良反应监测记录",
                List.of("编号", "报告者信息", "发生不良反应者信息", "症状或者体征", "严重程度", "发生日期", "获知日期", "报告日期", "报告截止日", "监测报告编号", "化妆品名称",
                        "注册证或备案编号", "生产批号", "开始使用日期", "停用日期", "医疗机构诊疗情况", "可能的原因（调查）", "和产品质量的关系", "分析评价", "风险控制措施",
                        "自查报告", "自查报告截止日", "自查报告报送日期", "监测记录缺的内容", "状态"),
                complaints.adverseRows(from, to).stream().map(c -> row(c.complaintNo(), c.consumer(), c.affectedPerson(), c.symptoms(), c.severityLabel(),
                        c.occurredOn(), c.receivedDate(), c.reportedDate(), c.reportDeadline(), c.reportNo(), c.itemName(), c.filingNo(), c.batchNo(), c.usedFrom(),
                        c.usedTo(), c.medical(), c.investigation(), c.relationLabel(), c.evaluation(), c.capa(), c.causeCheckNo(), c.analysisDeadline(),
                        c.analysisReportedOn(), String.join("、", c.missingRecord()), c.statusLabel())).toList()));
    }

    @Bean
    ReportDefinition vigilanceStaffExport() {
        return ReportDefinition.of("vigilance-staff", (from, to) -> new ReportTable("投诉处理和不良反应监测人员",
                List.of("职责", "账号", "姓名", "知识和培训情况", "开始日期", "卸任日期", "卸任原因", "账号状态"),
                staff.ledger().staff().stream().map(s -> row(s.dutyLabel(), s.username(), s.personName(), s.qualification(), s.startedOn(), s.endedOn(),
                        s.endReason(), s.usable() ? "在用" : "已停用")).toList()));
    }
}
