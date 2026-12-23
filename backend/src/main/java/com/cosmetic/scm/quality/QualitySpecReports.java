package com.cosmetic.scm.quality;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 成品出厂检验项目的导出。所有内部岗位都能导，权限、行数、审计和生成文件由 ReportService 统一做。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class QualitySpecReports {

    private final FactoryTests factoryTests;

    @Bean
    ReportDefinition fgFactoryTestsExport() {
        return ReportDefinition.of("fg-factory-tests", (from, to) -> fgFactoryTests());
    }

    private ReportTable fgFactoryTests() {
        List<List<Object>> rows = new ArrayList<>();
        factoryTests.products().forEach(p -> rows.add(row(p.itemCode(), p.itemName(), p.status() == com.cosmetic.scm.domain.rules.FactoryTestRule.Status.OK ? "已标出" : p.statusLabel(),
                p.specNo(), p.specVersion() == null ? null : "V" + p.specVersion(), p.lineCount(), String.join("、", p.factoryTests()), p.pendingSpecNo(),
                String.join("、", p.moNos()), String.join("、", p.batchNos()))));
        return new ReportTable("成品出厂检验项目", List.of("成品编码", "成品", "状态", "现行标准", "版本", "检验项数", "出厂检验项目", "待签批的标准", "没完工的生产单", "待放行批次"), rows);
    }
}
