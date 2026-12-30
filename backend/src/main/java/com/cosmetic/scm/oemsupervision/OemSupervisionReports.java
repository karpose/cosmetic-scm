package com.cosmetic.scm.oemsupervision;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（oem-supervision、oem-changes），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemSupervisionReports {

    private final OemSupervisionService oemSupervision;
    private final OemChangeService oemChanges;

    @Bean
    ReportDefinition oemSupervisionExport() {
        return ReportDefinition.of("oem-supervision", (from, to) -> oemSupervisionReport());
    }

    @Bean
    ReportDefinition oemChangesExport() {
        return ReportDefinition.of("oem-changes", (from, to) -> new ReportTable("受托厂条件变化", List.of("编号", "受托生产企业", "变化的方面", "怎么知道的", "发现日期", "变化情况",
                "状态", "评估意见", "在做委托单的处理", "更换受托厂的安排", "CAPA", "CAPA 状态", "评估人", "评估时间", "恢复依据", "恢复签批人", "恢复时间", "登记人", "登记时间",
                "撤回原因", "撤回人"),
                oemChanges.exportRows(from, to).stream().map(c -> row(c.changeNo(), c.factoryName(), c.typeLabels(), c.sourceLabel(), c.foundOn(), c.description(),
                        c.statusLabel(), c.opinion(), c.ordersPlan(), c.replacement(), c.capaNo(), c.capaStatusLabel(), c.assessedBy(), c.assessedAt(), c.resumeNote(),
                        c.resumedBy(), c.resumedAt(), c.createdBy(), c.createdAt(), c.cancelReason(), c.cancelledBy())).toList()));
    }

    @Bean
    ReportDefinition oemSupervisionPlansExport() {
        return ReportDefinition.of("oem-supervision-plans", (from, to) -> new ReportTable("受托生产年度监督计划",
                List.of("计划年份", "计划月份", "受托生产企业", "监督方式", "风险等级", "状态", "关联监督记录", "备注", "制定人", "制定时间"),
                oemSupervision.allPlans().stream().map(p -> row(p.planYear(), p.plannedMonth(), p.factoryName(), p.methodLabel(), p.riskLevel(),
                        p.statusLabel(), p.supervisionNo(), p.note(), p.createdBy(), p.createdAt())).toList()));
    }

    private ReportTable oemSupervisionReport() {
        List<List<Object>> rows = new ArrayList<>();
        oemSupervision.listAll().forEach(r -> rows.add(row(r.supervisionNo(), r.factoryName(), r.moNo(), r.fgName(), r.methodLabel(), r.supervisedOn(),
                r.scopeLabels(), r.participants(), r.content(), r.conclusionLabel(),
                r.findings().stream().map(f -> f.seq() + ". [" + f.severityLabel() + "] " + f.description() + (f.correction() == null ? "" : "；当场纠正：" + f.correction())
                        + (f.capaNo() == null ? "" : "；CAPA " + f.capaNo() + "（" + f.capaStatusLabel() + "）")).collect(java.util.stream.Collectors.joining("；")),
                r.statusLabel(), r.createdBy(), r.submittedBy(), r.submittedAt(), r.reviewedBy(), r.reviewedAt(), r.reviewNote(), r.cancelReason())));
        return new ReportTable("受托生产监督", List.of("编号", "受托生产企业", "委托单", "成品", "监督方式", "监督日期", "监督环节", "参加人员", "监督情况", "结论",
                "发现的问题", "状态", "登记人", "提交人", "提交时间", "审核人", "审核时间", "审核意见", "作废原因"), rows);
    }
}
