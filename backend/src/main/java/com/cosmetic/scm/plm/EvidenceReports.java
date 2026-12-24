package com.cosmetic.scm.plm;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（product-evidence）：检验报告和功效依据，每个成品每项一行。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class EvidenceReports {

    private final ProductEvidence evidence;

    @Bean
    ReportDefinition productEvidenceExport() {
        return ReportDefinition.of("product-evidence", (from, to) -> table());
    }

    private ReportTable table() {
        List<List<Object>> rows = new ArrayList<>();
        for (ProductEvidence.Row p : evidence.all()) {
            for (ProductEvidence.Need n : p.needs()) {
                rows.add(row(p.fgCode(), p.fgName(), "V" + p.versionNo(), p.special() ? "特殊化妆品" : "普通化妆品", p.filingNo(), n.test() ? "检验报告" : "功效宣称", n.title(),
                        switch (n.state()) {
                            case OK -> "齐";
                            case PENDING -> "待签批";
                            case MISSING -> "缺";
                            case NA -> n.test() ? "自行判断" : "不要求";
                        }, n.detail()));
            }
        }
        return new ReportTable("检验和功效", List.of("成品编码", "成品名称", "生效配方", "产品类别", "注册备案编号", "类型", "项目", "情况", "说明"), rows);
    }
}
