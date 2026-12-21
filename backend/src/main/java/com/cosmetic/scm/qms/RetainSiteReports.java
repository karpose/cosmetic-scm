package com.cosmetic.scm.qms;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（retain-sites），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class RetainSiteReports {

    private final RetainSiteService retainSites;

    @Bean
    ReportDefinition retainSitesExport() {
        return ReportDefinition.of("retain-sites", (from, to) -> retainSitesReport());
    }

    private ReportTable retainSitesReport() {
        List<List<Object>> rows = new ArrayList<>();
        retainSites.list().forEach(s -> rows.add(row(s.code(), s.name(), s.kindLabel(), s.address(), s.active() ? "在用" : "停用", s.usedSince(), s.firstRetainDate(),
                s.deadline(), s.stateLabel(), s.reportDate(), s.reportAuthority(), s.reportRef(), s.reportNote(), s.reportedBy(), s.reportedAt(),
                s.sampleCount(), s.heldCount(), s.note())));
        return new ReportTable("留样地点", List.of("编码", "名称", "类型", "地址", "状态", "上线前开始使用", "首次留样日", "报告截止日（按周一至周五估算）", "报告情况",
                "报告日期", "受理部门", "回执编号", "报告说明", "登记人", "登记时间", "留样份数", "在库份数", "备注"), rows);
    }
}
