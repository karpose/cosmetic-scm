package com.cosmetic.scm.plm;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（annual-reports）：普通化妆品年度报告、审核和提交。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class AnnualReportReports {

    private final AnnualReportService annual;

    @Bean
    ReportDefinition annualReportsExport() {
        return ReportDefinition.of("annual-reports", (from, to) -> new ReportTable("普通化妆品年度报告",
                List.of("成品编码", "成品名称", "备案编号", "提交年度", "生产、进口情况", "符合法规和标准的情况", "状态", "送审人", "审核人", "审核时间",
                        "提交日期", "回执编号", "提交登记人", "作废原因", "作废人", "作废时间"),
                annual.listAll().stream().map(r -> row(r.fgCode(), r.fgName(), r.filingNo(), r.reportYear(), r.production(), r.compliance(), r.statusLabel(),
                        r.preparedBy(), r.reviewedBy(), r.reviewedAt(), r.submittedDate(), r.receiptNo(), r.submittedBy(), r.voidReason(), r.voidedBy(),
                        r.voidedAt())).toList()));
    }
}
