package com.cosmetic.scm.planning;

import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 计划模块新增报表导出：分时段 MRP 缺口表、APS 有限产能排程清单。 */
@Configuration
public class PlanningReports {

    @Bean
    ReportDefinition planningMrpTimePhasedReport(PlanningService planning) {
        return ReportDefinition.of("planning-mrp-timephased", Capability.VIEW_FORMULA, (from, to) -> {
            List<List<Object>> rows = new ArrayList<>();
            for (PlanningService.TimePhasedMaterialRow r : planning.timePhasedMrp(new PlanningService.TimePhasedReq(8, List.of()))) {
                rows.add(row(r.code(), r.name(), r.itemType(), r.unit(), r.openingAvailable(),
                        r.safetyStock(), r.leadDays(), r.totalGross(), r.totalScheduledReceipt(),
                        r.totalShortage(), r.earliestOrderDate(), r.supplierName()));
            }
            return new ReportTable("分时段MRP物料需求计划", List.of(
                    "物料编码", "物料名称", "类型", "单位", "期初可用", "安全库存", "综合周期(天)",
                    "8周毛需求合计", "8周预计到货", "8周净缺口", "最早建议下单日", "推荐供应商"), rows);
        });
    }

    @Bean
    ReportDefinition planningApsScheduleReport(ApsSchedulingService aps) {
        return ReportDefinition.of("planning-aps-schedule", (from, to) -> {
            ApsSchedulingService.ApsBoard b = aps.board(30);
            List<List<Object>> rows = new ArrayList<>();
            for (ApsSchedulingService.ScheduleOrderRow o : b.orders()) {
                rows.add(row(o.moNo(), o.moTypeLabel(), o.statusLabel(), o.factoryName(), o.workAreaName(),
                        o.fgCode(), o.fgName(), o.plannedQty(), o.remainingQty(), o.plannedStartDate(),
                        o.plannedDate(), o.durationDays(), o.priority(), o.scheduleLocked() ? "已冻结" : "可重排",
                        o.resourceDailyCapacity(), o.overloaded() ? "超载" : "正常", o.areaConflict() ? "区域冲突" : "无"));
            }
            return new ReportTable("APS有限产能排程清单", List.of(
                    "生产单号", "类型", "状态", "生产方", "排产区域", "成品编码", "成品名称",
                    "计划量", "剩余量", "计划开工日", "计划完工日", "跨度(天)", "优先级", "冻结状态",
                    "资源日产能", "负荷状态", "区域冲突"), rows);
        });
    }

    private static List<Object> row(Object... cells) {
        List<Object> out = new ArrayList<>(cells.length);
        for (Object c : cells) {
            out.add(c);
        }
        return out;
    }
}
