package com.cosmetic.scm.sourcing;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.sourcing.SupplyTermService.TermRow;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（supply-terms）：采购周期、起订量和最近一年的实际周期。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class SupplyTermReports {

    private final SupplyTermService service;

    @Bean
    ReportDefinition supplyTermsExport() {
        return ReportDefinition.of("supply-terms", (from, to) -> table());
    }

    private ReportTable table() {
        List<List<Object>> rows = new ArrayList<>();
        for (TermRow r : service.list()) {
            rows.add(row(r.partnerCode(), r.partnerName(), r.partnerKind().getLabel(), r.itemCode(), r.itemName(), r.unit(), r.registered() ? "已登记" : "没登记",
                    r.leadDays(), r.minOrderQty(), r.orderMultiple(), r.actualCount(), r.actualAvg(), r.actualMax(), r.note(), r.updatedBy(), r.updatedAt()));
        }
        return new ReportTable("采购周期和起订量", List.of("单位编码", "单位", "类别", "物料编码", "物料", "单位（计量）", "登记情况",
                "周期（天）", "起订量", "订货倍数", "近一年实际单数", "实际平均（天）", "实际最长（天）", "备注", "登记人", "登记时间"), rows);
    }
}
