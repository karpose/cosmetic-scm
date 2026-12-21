package com.cosmetic.scm.oemsupervision;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（oem-supervision），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemSupervisionReports {

    private final OemSupervisionService oemSupervision;

    @Bean
    ReportDefinition oemSupervisionExport() {
        return ReportDefinition.of("oem-supervision", (from, to) -> oemSupervisionReport());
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
